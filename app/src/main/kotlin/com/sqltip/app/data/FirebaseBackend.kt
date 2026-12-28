package com.sqltip.app.data

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseOptions
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.sqltip.app.firebaseEmulator
import com.sqltip.app.sync.AccountException
import com.sqltip.app.sync.AccountUser
import com.sqltip.app.sync.AuthError
import com.sqltip.app.sync.AuthGateway
import com.sqltip.app.sync.CloudDoc
import com.sqltip.app.sync.CloudStore
import kotlinx.coroutines.tasks.await

class FirebaseBackend(val auth: AuthGateway, val cloud: CloudStore) {
    companion object {
        fun create(context: Context): FirebaseBackend {
            val emulator = firebaseEmulator()
            val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(
                context.applicationContext,
                FirebaseOptions.Builder()
                    .setProjectId(if (emulator != null) emulator.projectId else FirebaseConfig.PROJECT_ID)
                    .setApplicationId(FirebaseConfig.APP_ID)
                    .setApiKey(FirebaseConfig.API_KEY)
                    .build(),
            )
            val auth = FirebaseAuth.getInstance(app)
            val store = FirebaseFirestore.getInstance(app)
            emulator?.let {
                auth.useEmulator(it.host, 9099)
                store.useEmulator(it.host, 8080)
            }
            // The app keeps its own copy of progress; no second, account-unaware copy on disk.
            store.firestoreSettings = FirebaseFirestoreSettings.Builder(store.firestoreSettings)
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                .build()
            return FirebaseBackend(FirebaseAuthGateway(auth), FirestoreCloudStore(store))
        }
    }
}

private suspend fun <T> translated(creating: Boolean = false, block: suspend () -> T): T = try {
    block()
} catch (e: FirebaseNetworkException) {
    throw AccountException(AuthError.NETWORK)
} catch (e: FirebaseTooManyRequestsException) {
    throw AccountException(AuthError.TOO_MANY)
} catch (e: FirebaseAuthException) {
    throw AccountException(
        when (e.errorCode) {
            "ERROR_INVALID_EMAIL" -> AuthError.BAD_EMAIL
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> AuthError.OTHER_METHOD
            "ERROR_USER_MISMATCH" -> AuthError.USER_MISMATCH
            "ERROR_WEAK_PASSWORD" -> AuthError.WEAK_PASSWORD
            "ERROR_REQUIRES_RECENT_LOGIN" -> AuthError.RECENT_LOGIN
            "ERROR_USER_TOKEN_EXPIRED", "ERROR_INVALID_USER_TOKEN", "ERROR_USER_DISABLED" -> AuthError.EXPIRED
            else -> if (creating) AuthError.CANNOT_CREATE else AuthError.BAD_CREDENTIALS
        }
    )
}

private class FirebaseAuthGateway(private val auth: FirebaseAuth) : AuthGateway {
    override fun observe(listener: (AccountUser?) -> Unit) {
        auth.addAuthStateListener { a ->
            listener(a.currentUser?.let { u ->
                AccountUser(u.uid, u.email.orEmpty(), u.providerData.none { it.providerId == EmailAuthProvider.PROVIDER_ID })
            })
        }
    }

    override suspend fun signUp(email: String, password: String): Unit = translated(creating = true) {
        auth.createUserWithEmailAndPassword(email, password).await()
    }

    override suspend fun signIn(email: String, password: String): Unit = translated {
        auth.signInWithEmailAndPassword(email, password).await()
    }

    override suspend fun signInWithGoogle(idToken: String): Unit = translated {
        auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
    }

    override suspend fun sendPasswordReset(email: String) {
        try {
            translated { auth.sendPasswordResetEmail(email).await() }
        } catch (e: AccountException) {
            // An unknown address must look the same as a known one.
            if (e.error != AuthError.BAD_CREDENTIALS) throw e
        }
    }

    private fun user() = auth.currentUser ?: throw AccountException(AuthError.EXPIRED)

    override suspend fun reauthenticate(password: String?, googleIdToken: String?): Unit = translated {
        val user = user()
        val credential = if (googleIdToken != null) GoogleAuthProvider.getCredential(googleIdToken, null)
        else EmailAuthProvider.getCredential(user.email.orEmpty(), password.orEmpty().ifEmpty { " " })
        user.reauthenticate(credential).await()
    }

    override suspend fun verify() {
        try {
            translated { user().reload().await() }
        } catch (e: AccountException) {
            // A deleted user comes back as "user not found".
            throw if (e.error == AuthError.BAD_CREDENTIALS) AccountException(AuthError.EXPIRED) else e
        }
    }

    override suspend fun delete(): Unit = translated { user().delete().await() }

    override fun signOut() = auth.signOut()
}

private class FirestoreCloudStore(private val store: FirebaseFirestore) : CloudStore {
    private fun doc(uid: String) = store.collection("users").document(uid)

    override suspend fun update(uid: String, change: (CloudDoc?) -> CloudDoc?) {
        store.runTransaction<Unit> { tx ->
            val snapshot = tx.get(doc(uid))
            val old = if (!snapshot.exists()) null
            else CloudDoc(snapshot.getString("progress").orEmpty(), snapshot.getLong("schemaVersion")?.toInt() ?: 0)
            change(old)?.let {
                tx.set(
                    doc(uid),
                    mapOf("progress" to it.progress, "schemaVersion" to it.schemaVersion, "updatedAt" to FieldValue.serverTimestamp()),
                )
            }
            Unit
        }.await()
    }

    // In a transaction, so that offline it fails instead of staying queued.
    override suspend fun delete(uid: String) {
        store.runTransaction<Unit> { tx ->
            tx.delete(doc(uid))
            Unit
        }.await()
    }
}
