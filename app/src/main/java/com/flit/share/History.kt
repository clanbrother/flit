package com.flit.share

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One finished transfer, kept on this phone only. */
data class Record(val title: String, val peer: String, val sent: Boolean, val time: Long)

fun recordTitle(files: List<Header>): String {
    val names = files.map { if (it.group.isEmpty()) it.name else it.group.substringBefore('|') }.distinct()
    return names.first() + if (names.size > 1) " and ${names.size - 1} more" else ""
}

class History(context: Context) {
    private val prefs = context.getSharedPreferences("flit", Context.MODE_PRIVATE)

    fun load(): List<Record> = runCatching {
        val all = JSONArray(prefs.getString("history", "[]"))
        List(all.length()) {
            val o = all.getJSONObject(it)
            Record(o.getString("title"), o.getString("peer"), o.getBoolean("sent"), o.getLong("time"))
        }
    }.getOrDefault(emptyList())

    /** Adds to the top and keeps the latest 20. */
    fun add(record: Record): List<Record> {
        val list = (listOf(record) + load()).take(20)
        val all = JSONArray()
        list.forEach {
            all.put(JSONObject().put("title", it.title).put("peer", it.peer).put("sent", it.sent).put("time", it.time))
        }
        prefs.edit().putString("history", all.toString()).apply()
        return list
    }
}
