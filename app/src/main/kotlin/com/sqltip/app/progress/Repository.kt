package com.sqltip.app.progress

import com.sqltip.app.content.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** Where progress lives. A synced implementation can wrap this one and use [merge]. */
interface ProgressRepository {
    val progress: StateFlow<Progress>
    fun update(change: (Progress) -> Progress)
    fun reset(now: Long)
    var examSession: ExamSession?
    var lastResult: ExamResult?
    /** The account this device's progress belongs to, or null for a guest. */
    var owner: String?
    /** The course shown on the home screen. A choice of this device: never synced, kept on reset. */
    var track: String
    /** Returns to an empty guest state. Unlike [reset], this is never synced. */
    fun clear()
}

/** Minimal string key-value store, backed by SharedPreferences on Android. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class StoredProgressRepository(private val store: KeyValueStore) : ProgressRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(read("progress", Progress.serializer()) ?: Progress())
    override val progress: StateFlow<Progress> = state

    @Synchronized
    override fun update(change: (Progress) -> Progress) {
        state.value = change(state.value)
        store.put("progress", json.encodeToString(Progress.serializer(), state.value))
    }

    @Synchronized
    override fun reset(now: Long) {
        examSession = null
        lastResult = null
        update { Progress(resetAt = now) }
    }

    override var examSession: ExamSession?
        get() = read("exam", ExamSession.serializer())
        set(value) = store.put("exam", value?.let { json.encodeToString(ExamSession.serializer(), it) })

    override var lastResult: ExamResult?
        get() = read("result", ExamResult.serializer())
        set(value) = store.put("result", value?.let { json.encodeToString(ExamResult.serializer(), it) })

    override var owner: String?
        get() = store.get("owner")
        set(value) = store.put("owner", value)

    override var track: String
        get() = store.get("track") ?: Track.SQL
        set(value) = store.put("track", value)

    @Synchronized
    override fun clear() {
        examSession = null
        lastResult = null
        update { Progress() }
        owner = null
    }

    private fun <T> read(key: String, serializer: KSerializer<T>): T? =
        store.get(key)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
}
