package com.alomessi.autoflow.data

import org.json.JSONArray
import org.json.JSONObject

data class MacroStep(
    val type: String,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val durationMs: Long,
    val delayBeforeMs: Long,
    val text: String = "",
    val packageName: String = "",
    val className: String = "",
    val viewId: String = "",
    val nodeText: String = "",
    val contentDescription: String = "",
    val boundsLeft: Int = 0,
    val boundsTop: Int = 0,
    val boundsRight: Int = 0,
    val boundsBottom: Int = 0,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val semanticAction: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type)
        .put("startX", startX.toDouble())
        .put("startY", startY.toDouble())
        .put("endX", endX.toDouble())
        .put("endY", endY.toDouble())
        .put("durationMs", durationMs)
        .put("delayBeforeMs", delayBeforeMs)
        .put("text", text)
        .put("packageName", packageName)
        .put("className", className)
        .put("viewId", viewId)
        .put("nodeText", nodeText)
        .put("contentDescription", contentDescription)
        .put("boundsLeft", boundsLeft)
        .put("boundsTop", boundsTop)
        .put("boundsRight", boundsRight)
        .put("boundsBottom", boundsBottom)
        .put("screenWidth", screenWidth)
        .put("screenHeight", screenHeight)
        .put("semanticAction", semanticAction)

    companion object {
        const val TYPE_LAUNCH = "launch"
        const val TYPE_TAP = "tap"
        const val TYPE_LONG_TAP = "longTap"
        const val TYPE_SWIPE = "swipe"
        const val TYPE_TEXT = "text"
        const val TYPE_WAIT = "wait"

        const val ACTION_CLICK = "click"
        const val ACTION_LONG_CLICK = "longClick"
        const val ACTION_SCROLL_FORWARD = "scrollForward"
        const val ACTION_SCROLL_BACKWARD = "scrollBackward"
        const val ACTION_SCROLL_LEFT = "scrollLeft"
        const val ACTION_SCROLL_RIGHT = "scrollRight"
        const val ACTION_SET_TEXT = "setText"

        fun fromJson(json: JSONObject): MacroStep = MacroStep(
            type = json.optString("type", TYPE_TAP),
            startX = json.optDouble("startX", 0.0).toFloat(),
            startY = json.optDouble("startY", 0.0).toFloat(),
            endX = json.optDouble("endX", 0.0).toFloat(),
            endY = json.optDouble("endY", 0.0).toFloat(),
            durationMs = json.optLong("durationMs", 80L).coerceAtLeast(1L),
            delayBeforeMs = json.optLong("delayBeforeMs", 250L).coerceAtLeast(0L),
            text = json.optString("text", ""),
            packageName = json.optString("packageName", ""),
            className = json.optString("className", ""),
            viewId = json.optString("viewId", ""),
            nodeText = json.optString("nodeText", ""),
            contentDescription = json.optString("contentDescription", ""),
            boundsLeft = json.optInt("boundsLeft", 0),
            boundsTop = json.optInt("boundsTop", 0),
            boundsRight = json.optInt("boundsRight", 0),
            boundsBottom = json.optInt("boundsBottom", 0),
            screenWidth = json.optInt("screenWidth", 0),
            screenHeight = json.optInt("screenHeight", 0),
            semanticAction = json.optString("semanticAction", "")
        )
    }
}

data class Macro(
    val id: Long,
    val name: String,
    val targetPackage: String,
    val createdAt: Long,
    val steps: List<MacroStep>
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("targetPackage", targetPackage)
        .put("createdAt", createdAt)
        .put("steps", JSONArray().apply { steps.forEach { put(it.toJson()) } })

    companion object {
        fun create(name: String, targetPackage: String): Macro = Macro(
            id = System.currentTimeMillis(),
            name = name.ifBlank { "مهمة جديدة" },
            targetPackage = targetPackage.trim(),
            createdAt = System.currentTimeMillis(),
            steps = emptyList()
        )

        fun fromJson(json: JSONObject): Macro {
            val array = json.optJSONArray("steps") ?: JSONArray()
            val parsedSteps = buildList {
                for (index in 0 until array.length()) {
                    val step = array.optJSONObject(index) ?: continue
                    add(MacroStep.fromJson(step))
                }
            }
            return Macro(
                id = json.optLong("id", System.currentTimeMillis()),
                name = json.optString("name", "مهمة بدون اسم"),
                targetPackage = json.optString("targetPackage", ""),
                createdAt = json.optLong("createdAt", System.currentTimeMillis()),
                steps = parsedSteps
            )
        }
    }
}
