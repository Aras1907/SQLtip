package com.sqltip.app

import com.sqltip.app.content.Content
import java.io.File

val contentDir = File(System.getProperty("content.dir") ?: "../content")
val content: Content by lazy { Content.load { File(contentDir, it).readText() } }
