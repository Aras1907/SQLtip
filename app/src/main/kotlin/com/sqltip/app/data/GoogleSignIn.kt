package com.sqltip.app.data

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.sqltip.app.sync.AccountException
import com.sqltip.app.sync.AuthError

/** What to tell the user when Credential Manager returns no Google account. */
fun googleError(e: GetCredentialException): AuthError = when (e) {
    is GetCredentialCancellationException -> AuthError.CANCELLED
    is NoCredentialException -> AuthError.NO_GOOGLE_ACCOUNT
    else -> AuthError.UNKNOWN
}

/** Asks Credential Manager for a Google ID token. [context] must be an activity. */
suspend fun googleIdToken(context: Context): String {
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(GetSignInWithGoogleOption.Builder(FirebaseConfig.GOOGLE_WEB_CLIENT_ID).build())
        .build()
    val credential = try {
        CredentialManager.create(context).getCredential(context, request).credential
    } catch (e: GetCredentialException) {
        throw AccountException(googleError(e))
    }
    if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        throw AccountException(AuthError.UNKNOWN)
    }
    return GoogleIdTokenCredential.createFrom(credential.data).idToken
}
