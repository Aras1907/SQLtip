package com.sqltip.app.data

import android.content.Context
import com.sqltip.app.content.Content
import com.sqltip.app.progress.KeyValueStore

class PreferencesStore(context: Context) : KeyValueStore {
    private val prefs = context.getSharedPreferences("sqltip", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

/** The content/ folder is packaged as the asset root. */
fun loadContent(context: Context): Content =
    Content.load { path -> context.assets.open(path).bufferedReader().use { it.readText() } }
