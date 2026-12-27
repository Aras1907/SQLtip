package com.sqltip.app.sync

import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.ProgressRepository
import com.sqltip.app.progress.merge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

enum class SyncStatus { IDLE, SYNCING, SYNCED, OFFLINE, OUTDATED }

data class AccountState(
    val user: AccountUser? = null,
    /** The login ended but this device still holds that account's progress. */
    val expired: Boolean = false,
    val status: SyncStatus = SyncStatus.IDLE,
)

/**
 * Keeps the local progress and the signed-in user's document equal, using [merge].
 * Must be used from a single thread (the main dispatcher in the app).
 */
class SyncEngine(
    private val repository: ProgressRepository,
    private val auth: AuthGateway,
    private val cloud: CloudStore,
    private val scope: CoroutineScope,
    /** Called whenever local data is thrown away, so the UI can forget drafts and screens. */
    private val onCleared: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(AccountState())
    val account: StateFlow<AccountState> = state
    private val mutex = Mutex()
    @Volatile private var generation = 0
    private var synced: Progress? = null
    private var pending: Job? = null

    fun start() {
        auth.observe(::onUser)
        scope.launch {
            repository.progress.collect { if (state.value.user != null && it != synced) schedule(DEBOUNCE_MS) }
        }
    }

    private fun onUser(user: AccountUser?) {
        if (user != null && user.uid == state.value.user?.uid) return
        generation++
        synced = null
        pending?.cancel()
        if (user == null) {
            state.value = AccountState(expired = repository.owner != null)
            return
        }
        adopt(user.uid)
        state.value = AccountState(user)
        // At once: a debounce started by the change in adopt() must not postpone this.
        scope.launch { sync() }
    }

    /** Guest progress joins the account; another account's progress never does. */
    private fun adopt(uid: String) {
        when (repository.owner) {
            uid -> return
            // A guest's own reset must not wipe what the account already holds.
            null -> repository.update { it.copy(resetAt = 0) }
            else -> clearLocal()
        }
        repository.owner = uid
    }

    private fun clearLocal() {
        repository.clear()
        onCleared()
    }

    /** App start or return to the foreground. */
    fun resume() {
        if (state.value.user != null) scope.launch { sync() }
    }

    private fun schedule(delayMs: Long) {
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            // Run outside this job, so a newer change does not cancel a write half way.
            scope.launch { sync() }
        }
    }

    /** Returns true when the cloud holds everything this device has. */
    suspend fun sync(): Boolean = mutex.withLock {
        val user = state.value.user ?: return false
        val mine = generation
        state.value = state.value.copy(status = SyncStatus.SYNCING)
        var result: Progress? = null
        var outdated = false
        try {
            withTimeout(TIMEOUT_MS) {
                auth.verify()
                cloud.update(user.uid) { doc ->
                    outdated = false
                    result = null
                    if (mine != generation) return@update null
                    if (doc != null && doc.schemaVersion > Progress.VERSION) {
                        outdated = true
                        return@update null
                    }
                    // An unreadable document throws here and is left alone.
                    val remote = doc?.let { json.decodeFromString(Progress.serializer(), it.progress) }
                    val local = repository.progress.value
                    val merged = remote?.let { merge(it, local) } ?: local
                    result = merged
                    if (merged == remote) null
                    else CloudDoc(json.encodeToString(Progress.serializer(), merged), Progress.VERSION)
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (mine != generation) return false
            if (e is AccountException && e.error == AuthError.EXPIRED) {
                auth.signOut()
                onUser(null)
            } else {
                state.value = state.value.copy(status = SyncStatus.OFFLINE)
                schedule(RETRY_MS)
            }
            return false
        }
        if (mine != generation) return false
        if (outdated) {
            state.value = state.value.copy(status = SyncStatus.OUTDATED)
            return false
        }
        val merged = result ?: return false
        // Progress may have moved on while the transaction ran.
        val combined = merge(merged, repository.progress.value)
        synced = merged
        if (combined != repository.progress.value) repository.update { combined }
        state.value = state.value.copy(status = SyncStatus.SYNCED)
        if (combined != merged) schedule(DEBOUNCE_MS)
        return true
    }

    /** Signs out and empties the device. Without [force] it refuses when progress is not yet in the cloud. */
    suspend fun signOut(force: Boolean): Boolean {
        if (state.value.user != null && !sync() && !force) return false
        removeLocal()
        return true
    }

    /** Drops the login and this device's copy of the account's progress. */
    fun removeLocal() {
        generation++
        pending?.cancel()
        synced = null
        clearLocal()
        state.value = AccountState()
        auth.signOut()
    }

    /** Deletes the cloud document and then the login. Needs a fresh password (or Google token). */
    suspend fun deleteAccount(password: String?, googleIdToken: String? = null) {
        val user = state.value.user ?: throw AccountException(AuthError.EXPIRED)
        mutex.withLock {
            auth.reauthenticate(password, googleIdToken)
            try {
                withTimeout(TIMEOUT_MS) { cloud.delete(user.uid) }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                throw e as? AccountException ?: AccountException(AuthError.NETWORK)
            }
            pending?.cancel()
            auth.delete()
            generation++
            synced = null
            clearLocal()
            state.value = AccountState()
        }
    }

    companion object {
        const val DEBOUNCE_MS = 1500L
        const val RETRY_MS = 20_000L
        const val TIMEOUT_MS = 15_000L
    }
}
