package com.geniuskids.ytmp3

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class HistoryItem(val title: String, val uri: String, val time: Long, val quality: Int)

object HistoryStore {
    private const val KEY = "items"
    private const val MAX = 500

    fun load(ctx: Context): MutableList<HistoryItem> {
        val raw = ctx.getSharedPreferences("history", Context.MODE_PRIVATE).getString(KEY, "[]")
        val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
        val list = mutableListOf<HistoryItem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(HistoryItem(o.optString("t"), o.optString("u"), o.optLong("d"), o.optInt("q")))
        }
        return list
    }

    @Synchronized
    fun add(ctx: Context, item: HistoryItem) {
        val list = load(ctx)
        list.add(0, item)
        save(ctx, list.take(MAX))
    }

    @Synchronized
    fun remove(ctx: Context, item: HistoryItem) {
        save(ctx, load(ctx).filterNot { it.uri == item.uri && it.time == item.time })
    }

    @Synchronized
    fun clear(ctx: Context) = save(ctx, emptyList())

    private fun save(ctx: Context, list: List<HistoryItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.title).put("u", it.uri).put("d", it.time).put("q", it.quality))
        }
        ctx.getSharedPreferences("history", Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
