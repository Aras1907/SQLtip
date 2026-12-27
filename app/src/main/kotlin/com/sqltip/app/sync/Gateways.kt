package com.sqltip.app.sync

/** What the app needs from a login service and a document store. Firebase implements both. */
data class AccountUser(val uid: String, val email: String, val google: Boolean = false)

/** Messages never say whether an email address is registered. */
enum class AuthError(val message: String) {
    BAD_CREDENTIALS("Email or password is incorrect."),
    CANNOT_CREATE("Could not create an account with these details. If you already have one, sign in or reset your password."),
    WEAK_PASSWORD("Choose a longer password (at least 6 characters)."),
    BAD_EMAIL("That does not look like an email address."),
    NETWORK("No connection. Check your network and try again."),
    TOO_MANY("Too many attempts. Wait a little and try again."),
    RECENT_LOGIN("Sign in again, then retry."),
    EXPIRED("Your session has ended. Sign in again."),
    CANCELLED("Sign-in was cancelled."),
    UNKNOWN("Something went wrong. Please try again."),
}

class AccountException(val error: AuthError) : Exception(error.message)

/** All suspend functions throw [AccountException]. */
interface AuthGateway {
    /** Calls [listener] with the current user, now or once it is known, and on every change. */
    fun observe(listener: (AccountUser?) -> Unit)
    suspend fun signUp(email: String, password: String)
    suspend fun signIn(email: String, password: String)
    suspend fun signInWithGoogle(idToken: String)
    suspend fun sendPasswordReset(email: String)
    suspend fun reauthenticate(password: String?, googleIdToken: String?)
    /** Throws [AuthError.EXPIRED] if the login was revoked or deleted elsewhere. */
    suspend fun verify()
    suspend fun delete()
    fun signOut()
}

data class CloudDoc(val progress: String, val schemaVersion: Int)

interface CloudStore {
    /** Atomically reads the user's document and writes what [change] returns; null writes nothing. */
    suspend fun update(uid: String, change: (CloudDoc?) -> CloudDoc?)
    suspend fun delete(uid: String)
}
