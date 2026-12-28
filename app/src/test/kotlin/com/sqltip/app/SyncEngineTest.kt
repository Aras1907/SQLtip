package com.sqltip.app

import com.sqltip.app.progress.ExamRecord
import com.sqltip.app.progress.KeyValueStore
import com.sqltip.app.progress.Progress
import com.sqltip.app.progress.Solve
import com.sqltip.app.progress.StoredProgressRepository
import com.sqltip.app.sync.AccountException
import com.sqltip.app.sync.AccountUser
import com.sqltip.app.sync.AuthError
import com.sqltip.app.sync.AuthGateway
import com.sqltip.app.sync.CloudDoc
import com.sqltip.app.sync.CloudStore
import com.sqltip.app.sync.SyncEngine
import com.sqltip.app.sync.SyncStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeAuth : AuthGateway {
    var listener: (AccountUser?) -> Unit = {}
    var current: AccountUser? = null
    var revoked = false
    fun become(uid: String?) {
        current = uid?.let { AccountUser(it, "$it@example.com") }
        listener(current)
    }
    override fun observe(listener: (AccountUser?) -> Unit) {
        this.listener = listener
        listener(current)
    }
    override suspend fun signUp(email: String, password: String) = Unit
    override suspend fun signIn(email: String, password: String) = Unit
    override suspend fun signInWithGoogle(idToken: String) = Unit
    override suspend fun sendPasswordReset(email: String) = Unit
    override suspend fun reauthenticate(password: String?, googleIdToken: String?) {
        if (password != "right") throw AccountException(AuthError.BAD_CREDENTIALS)
    }
    override suspend fun verify() {
        if (revoked) throw AccountException(AuthError.EXPIRED)
    }
    override suspend fun delete() = become(null)
    override fun signOut() = become(null)
}

private class FakeCloud : CloudStore {
    val docs = HashMap<String, CloudDoc>()
    var online = true
    var writes = 0
    private fun check() {
        if (!online) throw AccountException(AuthError.NETWORK)
    }
    override suspend fun update(uid: String, change: (CloudDoc?) -> CloudDoc?) {
        check()
        change(docs[uid])?.let { docs[uid] = it; writes++ }
    }
    override suspend fun delete(uid: String) {
        check()
        docs.remove(uid)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SyncEngineTest {
    private val auth = FakeAuth()
    private val cloud = FakeCloud()
    private val repo = StoredProgressRepository(object : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    })
    private var cleared = 0

    private fun solve(id: String, at: Long = 10) = repo.update { it.copy(solved = it.solved + (id to Solve(20, 0, at))) }

    private fun cloudProgress(uid: String) = Json.decodeFromString(Progress.serializer(), cloud.docs.getValue(uid).progress)

    private fun put(uid: String, p: Progress, version: Int = Progress.VERSION) {
        cloud.docs[uid] = CloudDoc(Json.encodeToString(Progress.serializer(), p), version)
    }

    private fun run(block: suspend TestScope.(SyncEngine) -> Unit) = runTest {
        val engine = SyncEngine(repo, auth, cloud, backgroundScope) { cleared++ }
        engine.start()
        runCurrent()
        block(engine)
    }

    private fun TestScope.signIn(uid: String?) {
        auth.become(uid)
        advanceTimeBy(100)
        runCurrent()
    }

    private fun TestScope.settle() {
        advanceTimeBy(SyncEngine.DEBOUNCE_MS + 100)
        runCurrent()
    }

    @Test fun guestProgressMergesIntoTheAccount() = run { engine ->
        put("a", Progress(solved = mapOf("cloud" to Solve(20, 0, 5))))
        solve("guest")
        signIn("a")
        assertEquals(setOf("cloud", "guest"), repo.progress.value.solved.keys)
        assertEquals(setOf("cloud", "guest"), cloudProgress("a").solved.keys)
        assertEquals("a", repo.owner)
        assertEquals(SyncStatus.SYNCED, engine.account.value.status)
    }

    @Test fun aGuestResetDoesNotWipeTheAccount() = run {
        put("a", Progress(solved = mapOf("cloud" to Solve(20, 0, 5))))
        repo.reset(100)
        signIn("a")
        assertEquals(setOf("cloud"), cloudProgress("a").solved.keys)
    }

    @Test fun changesAreSavedAfterAShortDelay() = run {
        signIn("a")
        val writes = cloud.writes
        solve("x")
        solve("y")
        settle()
        assertEquals(setOf("x", "y"), cloudProgress("a").solved.keys)
        assertEquals(writes + 1, cloud.writes)
    }

    @Test fun signingOutEmptiesTheDeviceAndTheNextUserGetsNothing() = run { engine ->
        solve("mine")
        signIn("a")
        assertTrue(engine.signOut(force = false))
        assertEquals(Progress(), repo.progress.value)
        assertNull(repo.owner)
        assertFalse(engine.account.value.expired)
        assertEquals(1, cleared)
        signIn("b")
        assertTrue(cloudProgress("b").solved.isEmpty())
        assertEquals(setOf("mine"), cloudProgress("a").solved.keys)
    }

    @Test fun signOutWarnsWhenNotSynced() = run { engine ->
        signIn("a")
        cloud.online = false
        solve("offline")
        assertFalse(engine.signOut(force = false))
        assertEquals(setOf("offline"), repo.progress.value.solved.keys)
        assertEquals("a", repo.owner)
        assertTrue(engine.signOut(force = true))
        assertEquals(Progress(), repo.progress.value)
    }

    @Test fun offlineWorkCatchesUp() = run { engine ->
        signIn("a")
        cloud.online = false
        solve("later")
        settle()
        assertEquals(SyncStatus.OFFLINE, engine.account.value.status)
        cloud.online = true
        advanceTimeBy(SyncEngine.RETRY_MS + 100)
        runCurrent()
        assertEquals(setOf("later"), cloudProgress("a").solved.keys)
        assertEquals(SyncStatus.SYNCED, engine.account.value.status)
    }

    @Test fun anExpiredSessionKeepsProgressAndNeverLeaksItToAnotherUser() = run { engine ->
        solve("a-work")
        signIn("a")
        auth.revoked = true
        engine.resume()
        settle()
        assertTrue(engine.account.value.expired)
        assertNull(engine.account.value.user)
        assertEquals(setOf("a-work"), repo.progress.value.solved.keys)
        auth.revoked = false
        put("b", Progress())
        signIn("b")
        assertTrue(repo.progress.value.solved.isEmpty())
        assertTrue(cloudProgress("b").solved.isEmpty())
    }

    @Test fun theSameUserGetsTheirOfflineWorkBack() = run {
        signIn("a")
        signIn(null)
        solve("while-expired")
        signIn("a")
        assertEquals(setOf("while-expired"), cloudProgress("a").solved.keys)
    }

    @Test fun aNewerDocumentIsNeverOverwritten() = run { engine ->
        put("a", Progress(version = 9), version = 9)
        val before = cloud.docs["a"]
        solve("x")
        signIn("a")
        assertEquals(SyncStatus.OUTDATED, engine.account.value.status)
        assertEquals(before, cloud.docs["a"])
        assertEquals(setOf("x"), repo.progress.value.solved.keys)
    }

    @Test fun anUnreadableDocumentIsLeftAlone() = run { engine ->
        cloud.docs["a"] = CloudDoc("{oops", Progress.VERSION)
        solve("x")
        signIn("a")
        assertEquals("{oops", cloud.docs.getValue("a").progress)
        assertEquals(setOf("x"), repo.progress.value.solved.keys)
        assertEquals(SyncStatus.OFFLINE, engine.account.value.status)
    }

    @Test fun resetReachesTheCloudAndOlderDataStaysGone() = run { engine ->
        solve("old", at = 10)
        signIn("a")
        repo.reset(50)
        settle()
        assertEquals(Progress(resetAt = 50), cloudProgress("a"))
        // Another device still holding the old record syncs afterwards.
        repo.update { Progress(solved = mapOf("old" to Solve(20, 0, 10))) }
        engine.sync()
        assertTrue(repo.progress.value.solved.isEmpty())
        assertTrue(cloudProgress("a").solved.isEmpty())
    }

    @Test fun recordsOfUnknownExercisesSurviveASync() = run { engine ->
        val newer = Progress(
            solved = mapOf("z99-1" to Solve(15, 0, 5)),
            exams = mapOf("z-final" to ExamRecord(90, 5, 50, 5)),
        )
        put("ann", newer)
        solve("u01-1")
        signIn("ann")
        engine.sync()
        val stored = cloudProgress("ann")
        assertEquals(setOf("u01-1", "z99-1"), stored.solved.keys)
        assertEquals(newer.exams, stored.exams)
        assertEquals(stored.solved, repo.progress.value.solved)
    }

    @Test fun deletingNeedsThePasswordAndRemovesEverything() = run { engine ->
        solve("x")
        signIn("a")
        var error: AuthError? = null
        backgroundScope.launch {
            try {
                engine.deleteAccount("wrong")
            } catch (e: AccountException) {
                error = e.error
            }
        }
        runCurrent()
        assertEquals(AuthError.BAD_CREDENTIALS, error)
        assertTrue("a" in cloud.docs)
        engine.deleteAccount("right")
        settle()
        assertFalse("a" in cloud.docs)
        assertNull(auth.current)
        assertEquals(Progress(), repo.progress.value)
        assertFalse(engine.account.value.expired)
    }
}
