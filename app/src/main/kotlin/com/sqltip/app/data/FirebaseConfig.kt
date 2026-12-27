package com.sqltip.app.data

import com.sqltip.app.BuildConfig

/** The key and app id come from firebase.properties at build time; access is controlled by firestore.rules. */
object FirebaseConfig {
    const val PROJECT_ID = "sqltip"
    const val APP_ID = BuildConfig.FIREBASE_APP_ID
    const val API_KEY = BuildConfig.FIREBASE_API_KEY

    /** See docs/FIREBASE.md before turning this on. */
    const val GOOGLE_SIGN_IN = false
    const val GOOGLE_WEB_CLIENT_ID = ""
}
