package com.alomessi.autoflow.data

import org.json.JSONArray
import org.json.JSONObject

data class NodeSelector(
    val packageName: String = "",
    val viewId: String = "",
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val boundsLeft: Int = 0,
    val boundsTop: Int = 0,
    val boundsRight: Int = 0,
    val boundsBottom: Int = 0,
    val clickable: Boolean = false,
    val scrollable: Boolean = false,
    val editable: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("packageName", packageName)
        .put("viewId", viewId)
        .put("text", text)
        .put("contentDescription", contentDescription)
        .put("className", className)
        .put("boundsLeft", boundsLeft)
        .put("boundsTop", boundsTop)
        .put("boundsRight", boundsRight)
        .put("boundsBottom", boundsBottom)
        .put("clickable", clickable)
        .put("scrollable", scrollable)
        .put("editable", editable)

    companion object {
        fun fromJson(json: JSONObject?): NodeSelector {
            if (json == null) return NodeSelector()
            return NodeSelector(
                packageName = json.optString("packageName", ""),
                viewId = json.optString("viewId", ""),
                text = json.optString("text", ""),
                contentDescription = json.optString("contentDescription", ""),
                className = json.optString("className", ""),
                boundsLeft = json.optInt("boundsLeft", 0),
                boundsTop = json.optInt("boundsTop", 0),
                boundsRight = json.optInt("boundsRight", 0),
                boundsBottom = json.optInt("boundsBottom", 0),
                clickable = json.optBoolean("clickable", false),
                scrollable = json.optBoolean("scrollable", false),
                editable = json.optBoolean("editable", false)
            )
        }
    }
}

data class MacroStep(
    val type: String,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val durationMs: Long,
    val delayBeforeMs: Long,
    val text: String = "",
    val selector: NodeSelector = NodeSelector(),
    val direction: String = "",
    val description: String = ""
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
        .put("selector", selector.toJson())
        .put("direction", direction)
        .put("description", description)

    companion object {
        const val TYPE_TAP = "tap"
        const val TYPE_SWIPE = "swipe"
        const val TYPE_TEXT = "text"
        const val TYPE_WAIT = "wait"

        const val DIR_FORWARD = "forward"
        const val DIR_BACKWARD = "backward"
        const val DIR_LEFT = "left"
        const val DIR_RIGHT = "right"

        fun fromJson(json: JSONObject): MacroStep = MacroStep(
            type = json.optString("type", TYPE_TAP),
            startX = json.optDouble("startX", 0.0).toFloat(),
            startY = json.optDouble("startY", 0.0).toFloat(),
            endX = json.optDouble("endX", 0.0).toFloat(),
            endY = json.optDouble("endY", 0.0).toFloat(),
            durationMs = json.optLong("durationMs", 80L).coerceAtLeast(1L),
            delayBeforeMs = json.optLong("delayBeforeMs", 250L).coerceAtLeast(0L),
            text = json.optString("text", ""),
            selector = NodeSelector.fromJson(json.optJSONObject("selector")),
            direction = json.optString("direction", ""),
            description = json.optString("description", "")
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
    fun toJson(): JSONObject {
        val stepsArray = JSONArray()
        steps.forEach { stepsArray.put(it.toJson()) }
        return JSONObject()
            .put("id", id)
            .put("name", name)
            .put("targetPackage", targetPackage)
            .put("createdAt", createdAt)
            .put("steps", stepsArray)
    }

    companion object {
        fun empty(name: String, targetPackage: String): Macro = Macro(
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
