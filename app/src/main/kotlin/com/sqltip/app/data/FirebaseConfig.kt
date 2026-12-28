package com.sqltip.app.data

import com.sqltip.app.BuildConfig

/** The key and app id come from firebase.properties at build time; access is controlled by firestore.rules. */
object FirebaseConfig {
    const val PROJECT_ID = "sqltip"
    const val APP_ID = BuildConfig.FIREBASE_APP_ID
    const val API_KEY = BuildConfig.FIREBASE_API_KEY

    /** "Continue with Google" is shown only when firebase.properties names the web client id; see docs/FIREBASE.md. */
    const val GOOGLE_WEB_CLIENT_ID: String = BuildConfig.GOOGLE_WEB_CLIENT_ID
    val GOOGLE_SIGN_IN: Boolean get() = GOOGLE_WEB_CLIENT_ID.isNotEmpty()
}
