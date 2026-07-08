package com.alomessi.autoflow.data

import android.content.Context
import org.json.JSONArray

class MacroRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getAll(): List<Macro> {
        val raw = prefs.getString(KEY_MACROS, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(Macro.fromJson(item))
            }
        }.sortedByDescending { it.createdAt }
    }

    fun getById(id: Long): Macro? = getAll().firstOrNull { it.id == id }

    fun upsert(macro: Macro) {
        val updated = getAll().filterNot { it.id == macro.id } + macro
        saveAll(updated.sortedByDescending { it.createdAt })
    }

    fun delete(id: Long) {
        saveAll(getAll().filterNot { it.id == id })
    }

    private fun saveAll(macros: List<Macro>) {
        val array = JSONArray()
        macros.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_MACROS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "autoflow_macros"
        private const val KEY_MACROS = "macros"
    }
}
