package com.sqltip.app

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import com.sqltip.app.data.googleError
import com.sqltip.app.sync.AuthError
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class GoogleSignInTest {
    @Test fun failuresHaveTheirOwnMessage() {
        assertEquals(AuthError.CANCELLED, googleError(GetCredentialCancellationException()))
        assertEquals(AuthError.NO_GOOGLE_ACCOUNT, googleError(NoCredentialException()))
        assertEquals(AuthError.UNKNOWN, googleError(GetCredentialUnknownException()))
    }

    /** The account messages are written twice on purpose and must stay identical. */
    @Test fun accountMessagesMatchTheWeb() {
        val web = File(System.getProperty("content.dir")!!).resolveSibling("web/src/sync/engine.ts").readText()
        val block = web.substringAfter("export const authMessages = {").substringBefore("} as const;")
        val messages = Regex("""(\w+): '((?:[^'\\]|\\.)*)'""").findAll(block).associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(AuthError.entries.associate { it.name to it.message }, messages)
    }
}
