package com.sqltip.app

/** Release builds only ever talk to the real project. */
class FirebaseEmulator(val host: String, val projectId: String)

fun firebaseEmulator(): FirebaseEmulator? = null
