package com.yourname.pdftoolkit.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which files the home screen shows: the pinned ones first, in the order they were pinned, then
 * what was opened last. A file taken off comes back when it is opened again.
 */
object KeepReading {
    private const val PINNED = "pinned"
    private const val HIDDEN = "hidden"
    private const val SHOWN = 8

    private fun prefs(context: Context) = context.getSharedPreferences("keep_reading", Context.MODE_PRIVATE)

    fun pinned(context: Context): List<String> = JSONArray(prefs(context).getString(PINNED, "[]"))
        .let { list -> List(list.length()) { list.getString(it) } }

    /** The files taken off, with the time each was last opened then. */
    private fun hidden(context: Context): Map<String, Long> = JSONObject(prefs(context).getString(HIDDEN, "{}")!!)
        .let { all -> all.keys().asSequence().associateWith(all::getLong) }

    @Synchronized
    private fun save(context: Context, pinned: List<String>, hidden: Map<String, Long>) =
        prefs(context).edit().putString(PINNED, JSONArray(pinned).toString()).putString(HIDDEN, JSONObject(hidden).toString()).apply()

    fun pin(context: Context, file: PersistedFile) =
        save(context, pinned(context) - file.uriString + file.uriString, hidden(context) - file.uriString)

    fun unpin(context: Context, file: PersistedFile) = save(context, pinned(context) - file.uriString, hidden(context))

    /** Takes [file] off the home screen. It stays in the list of recent files. */
    fun hide(context: Context, file: PersistedFile) =
        save(context, pinned(context) - file.uriString, hidden(context) + (file.uriString to file.lastAccessed))

    /** [uri] left the list of recent files altogether. */
    fun forget(context: Context, uri: String) = save(context, pinned(context) - uri, hidden(context) - uri)

    /** The file at [from] has the address [to] now. */
    fun moved(context: Context, from: String, to: String) {
        if (from != to) save(context, pinned(context).map { if (it == from) to else it }, hidden(context).mapKeys { if (it.key == from) to else it.key })
    }

    fun clear(context: Context) = save(context, emptyList(), emptyMap())

    /** What to show of the [recent] files, which come with the last opened first. */
    fun choose(context: Context, recent: List<PersistedFile>): List<PersistedFile> {
        val pinned = pinned(context)
        val hidden = hidden(context)
        val (first, rest) = recent.partition { it.uriString in pinned }
        val kept = first.sortedBy { pinned.indexOf(it.uriString) }
        // The same file can be listed as the original and as our copy.
        val others = (kept + rest).distinctBy { it.name to it.size }.drop(kept.distinctBy { it.name to it.size }.size)
            .filter { it.lastAccessed > (hidden[it.uriString] ?: Long.MIN_VALUE) }
        return kept.distinctBy { it.name to it.size } + others.take(SHOWN)
    }
}
