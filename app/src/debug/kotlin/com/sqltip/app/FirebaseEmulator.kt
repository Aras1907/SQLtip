package com.sqltip.app

/** Debug builds made with -Psqltip.emulator=true talk to the local Firebase emulators. */
class FirebaseEmulator(val host: String, val projectId: String)

fun firebaseEmulator(): FirebaseEmulator? =
    BuildConfig.EMULATOR_HOST.takeIf { it.isNotEmpty() }?.let { FirebaseEmulator(it, "demo-sqltip") }
