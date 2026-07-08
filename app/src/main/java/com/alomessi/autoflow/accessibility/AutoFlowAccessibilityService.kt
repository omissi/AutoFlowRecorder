package com.alomessi.autoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.alomessi.autoflow.data.Macro
import com.alomessi.autoflow.data.MacroRepository
import com.alomessi.autoflow.data.MacroStep
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AutoFlowAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: MacroRepository
    private var overlayRecorder: OverlayRecorder? = null
    private var statusOverlay: FloatingStatusOverlay? = null
    private var currentMacro: Macro? = null
    private val recordedSteps = mutableListOf<MacroStep>()
    private var receiverRegistered = false
    private var isRecording = false
    private var isRunning = false

    private var lastStepEventTime = 0L
    private var lastClickKey = ""
    private var lastClickTime = 0L
    private var lastScrollKey = ""
    private var lastScrollTime = 0L
    private var lastTextKey = ""
    private var lastTextTime = 0L
    private val lastScrollPosition = mutableMapOf<String, Pair<Int, Int>>()

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_START_RECORDING -> startRecording(intent)
                ACTION_STOP_RECORDING -> stopRecording(save = true)
                ACTION_RUN_MACRO -> runMacro(intent.getLongExtra(EXTRA_MACRO_ID, -1L))
                ACTION_STOP_RUNNING -> stopRunning()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = MacroRepository(this)
        statusOverlay = FloatingStatusOverlay(this)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        registerCommandReceiverIfNeeded()
        configureServiceForIdle()
        toast("تم تفعيل خدمة AutoFlow")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRecording || isRunning || event == null) return
        recordAccessibilityEvent(event)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(commandReceiver) }
            receiverRegistered = false
        }
        stopRecording(save = false)
        stopRunning()
        overlayRecorder?.remove()
        statusOverlay?.remove()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun registerCommandReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_START_RECORDING)
            addAction(ACTION_STOP_RECORDING)
            addAction(ACTION_RUN_MACRO)
            addAction(ACTION_STOP_RUNNING)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(commandReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(commandReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun configureServiceForIdle() {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.notificationTimeout = 120L
        info.packageNames = null
        serviceInfo = info
    }

    private fun configureServiceForRecording(targetPackage: String) {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED or
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.notificationTimeout = 35L
        info.packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        serviceInfo = info
    }

    private fun configureServiceForRunning(targetPackage: String) {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_CLICKED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.notificationTimeout = 80L
        info.packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        serviceInfo = info
    }

    private fun startRecording(intent: Intent) {
        stopRecording(save = false)
        stopRunning()

        val id = intent.getLongExtra(EXTRA_MACRO_ID, System.currentTimeMillis())
        val name = intent.getStringExtra(EXTRA_MACRO_NAME).orEmpty().ifBlank { "مهمة جديدة" }
        val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
        currentMacro = Macro(id, name, targetPackage, System.currentTimeMillis(), emptyList())
        recordedSteps.clear()
        resetRecordingState()
        configureServiceForRecording(targetPackage)
        isRecording = true

        if (targetPackage.isNotBlank()) {
            addRecordedStep(
                MacroStep(
                    type = MacroStep.TYPE_LAUNCH,
                    startX = 0f,
                    startY = 0f,
                    endX = 0f,
                    endY = 0f,
                    durationMs = 1L,
                    delayBeforeMs = 250L,
                    packageName = targetPackage,
                    semanticAction = "launch"
                )
            )
            launchTargetPackage(targetPackage)
        }

        mainHandler.postDelayed({
            overlayRecorder?.remove()
            overlayRecorder = OverlayRecorder(
                service = this,
                onStop = { stopRecording(save = true) }
            ).also {
                it.show()
                it.updateCounter(recordedSteps.size)
            }
            toast("بدأ التسجيل الاحترافي بدون تجميد")
        }, 420L)
    }

    private fun stopRecording(save: Boolean) {
        val wasRecording = isRecording
        isRecording = false
        overlayRecorder?.remove()
        overlayRecorder = null
        val macro = currentMacro
        if (save && wasRecording && macro != null) {
            val cleanSteps = compactSteps(recordedSteps)
            val finalMacro = macro.copy(steps = cleanSteps)
            repository.upsert(finalMacro)
            toast("تم حفظ المهمة: ${finalMacro.steps.size} خطوة")
        }
        currentMacro = null
        recordedSteps.clear()
        resetRecordingState()
        if (!isRunning) configureServiceForIdle()
    }

    private fun resetRecordingState() {
        lastStepEventTime = 0L
        lastClickKey = ""
        lastClickTime = 0L
        lastScrollKey = ""
        lastScrollTime = 0L
        lastTextKey = ""
        lastTextTime = 0L
        lastScrollPosition.clear()
    }

    private fun recordAccessibilityEvent(event: AccessibilityEvent) {
        val macro = currentMacro ?: return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName.isBlank() || packageName == applicationContext.packageName) return
        if (macro.targetPackage.isNotBlank() && packageName != macro.targetPackage) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordClick(event, isLong = false)
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> recordClick(event, isLong = true)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> recordScroll(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> recordTextChange(event)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> recordWindowWait(event)
        }
    }

    private fun recordWindowWait(event: AccessibilityEvent) {
        val now = event.safeEventTime()
        if (lastStepEventTime == 0L) {
            lastStepEventTime = now
            return
        }
        val delay = (now - lastStepEventTime).coerceIn(80L, 4_000L)
        if (delay >= 500L) {
            recordedSteps.add(
                MacroStep(
                    type = MacroStep.TYPE_WAIT,
                    startX = 0f,
                    startY = 0f,
                    endX = 0f,
                    endY = 0f,
                    durationMs = 1L,
                    delayBeforeMs = delay,
                    packageName = event.packageName?.toString().orEmpty()
                )
            )
            overlayRecorder?.updateCounter(recordedSteps.size)
        }
        lastStepEventTime = now
    }

    private fun recordClick(event: AccessibilityEvent, isLong: Boolean) {
        val rawSource = event.source ?: return
        val node = rawSource.bestActionNode()
        try {
            val rect = node.boundsRect()
            if (rect.width() <= 2 || rect.height() <= 2) return
            val now = event.safeEventTime()
            val selector = node.selectorKey(event.packageName?.toString().orEmpty())
            if (selector == lastClickKey && now - lastClickTime < 140L) return

            lastClickKey = selector
            lastClickTime = now

            val metrics = resources.displayMetrics
            val step = MacroStep(
                type = if (isLong) MacroStep.TYPE_LONG_TAP else MacroStep.TYPE_TAP,
                startX = rect.centerX().toFloat(),
                startY = rect.centerY().toFloat(),
                endX = rect.centerX().toFloat(),
                endY = rect.centerY().toFloat(),
                durationMs = if (isLong) 650L else 55L,
                delayBeforeMs = calculateDelay(now),
                packageName = event.packageName?.toString().orEmpty(),
                className = node.className?.toString().orEmpty(),
                viewId = node.viewIdResourceName.orEmpty(),
                nodeText = node.text?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                contentDescription = node.contentDescription?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                boundsLeft = rect.left,
                boundsTop = rect.top,
                boundsRight = rect.right,
                boundsBottom = rect.bottom,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                semanticAction = if (isLong) MacroStep.ACTION_LONG_CLICK else MacroStep.ACTION_CLICK
            )
            addRecordedStep(step)
        } finally {
            if (node !== rawSource) node.recycleSafely()
            rawSource.recycleSafely()
        }
    }

    private fun recordTextChange(event: AccessibilityEvent) {
        if (event.isPassword) return
        val text = event.text.joinToString(separator = "").trim()
        if (text.isBlank() || text.length > 300) return

        val source = event.source ?: return
        try {
            val rect = source.boundsRect()
            if (rect.width() <= 2 || rect.height() <= 2) return
            val now = event.safeEventTime()
            val key = source.selectorKey(event.packageName?.toString().orEmpty())
            val metrics = resources.displayMetrics
            val step = MacroStep(
                type = MacroStep.TYPE_TEXT,
                startX = rect.centerX().toFloat(),
                startY = rect.centerY().toFloat(),
                endX = rect.centerX().toFloat(),
                endY = rect.centerY().toFloat(),
                durationMs = 1L,
                delayBeforeMs = calculateDelay(now),
                text = text,
                packageName = event.packageName?.toString().orEmpty(),
                className = source.className?.toString().orEmpty(),
                viewId = source.viewIdResourceName.orEmpty(),
                nodeText = source.text?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                contentDescription = source.contentDescription?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                boundsLeft = rect.left,
                boundsTop = rect.top,
                boundsRight = rect.right,
                boundsBottom = rect.bottom,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                semanticAction = MacroStep.ACTION_SET_TEXT
            )

            val lastIndex = recordedSteps.lastIndex
            if (lastIndex >= 0 && recordedSteps[lastIndex].type == MacroStep.TYPE_TEXT && key == lastTextKey && now - lastTextTime < 1_800L) {
                recordedSteps[lastIndex] = step.copy(delayBeforeMs = recordedSteps[lastIndex].delayBeforeMs)
            } else {
                addRecordedStep(step)
            }
            lastTextKey = key
            lastTextTime = now
            overlayRecorder?.updateCounter(recordedSteps.size)
        } finally {
            source.recycleSafely()
        }
    }

    private fun recordScroll(event: AccessibilityEvent) {
        val source = event.source ?: return
        try {
            val rect = source.boundsRect()
            if (rect.width() <= 8 || rect.height() <= 8) return
            val now = event.safeEventTime()
            val key = source.selectorKey(event.packageName?.toString().orEmpty())
            if (key == lastScrollKey && now - lastScrollTime < 170L) return

            val direction = detectScrollDirection(event, key) ?: return
            lastScrollKey = key
            lastScrollTime = now

            val metrics = resources.displayMetrics
            val horizontal = direction == MacroStep.ACTION_SCROLL_LEFT || direction == MacroStep.ACTION_SCROLL_RIGHT
            val safeLeft = rect.left + rect.width() * 0.18f
            val safeRight = rect.right - rect.width() * 0.18f
            val safeTop = rect.top + rect.height() * 0.22f
            val safeBottom = rect.bottom - rect.height() * 0.22f
            val centerX = rect.centerX().toFloat()
            val centerY = rect.centerY().toFloat()

            val (sx, sy, ex, ey) = when (direction) {
                MacroStep.ACTION_SCROLL_FORWARD -> Quad(centerX, safeBottom, centerX, safeTop)
                MacroStep.ACTION_SCROLL_BACKWARD -> Quad(centerX, safeTop, centerX, safeBottom)
                MacroStep.ACTION_SCROLL_RIGHT -> Quad(safeRight, centerY, safeLeft, centerY)
                MacroStep.ACTION_SCROLL_LEFT -> Quad(safeLeft, centerY, safeRight, centerY)
                else -> return
            }

            addRecordedStep(
                MacroStep(
                    type = MacroStep.TYPE_SWIPE,
                    startX = sx,
                    startY = sy,
                    endX = ex,
                    endY = ey,
                    durationMs = if (horizontal) 360L else 420L,
                    delayBeforeMs = calculateDelay(now),
                    packageName = event.packageName?.toString().orEmpty(),
                    className = source.className?.toString().orEmpty(),
                    viewId = source.viewIdResourceName.orEmpty(),
                    nodeText = source.text?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                    contentDescription = source.contentDescription?.toString().orEmpty().take(MAX_SELECTOR_TEXT),
                    boundsLeft = rect.left,
                    boundsTop = rect.top,
                    boundsRight = rect.right,
                    boundsBottom = rect.bottom,
                    screenWidth = metrics.widthPixels,
                    screenHeight = metrics.heightPixels,
                    semanticAction = direction
                )
            )
        } finally {
            source.recycleSafely()
        }
    }

    private fun detectScrollDirection(event: AccessibilityEvent, key: String): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dy = event.scrollDeltaY
            val dx = event.scrollDeltaX
            if (abs(dy) >= abs(dx) && abs(dy) > 0) {
                return if (dy > 0) MacroStep.ACTION_SCROLL_FORWARD else MacroStep.ACTION_SCROLL_BACKWARD
            }
            if (abs(dx) > 0) {
                return if (dx > 0) MacroStep.ACTION_SCROLL_RIGHT else MacroStep.ACTION_SCROLL_LEFT
            }
        }

        val scrollX = event.scrollX
        val scrollY = event.scrollY
        val previous = lastScrollPosition[key]
        lastScrollPosition[key] = scrollX to scrollY
        if (previous != null) {
            val dx = scrollX - previous.first
            val dy = scrollY - previous.second
            if (abs(dy) >= abs(dx) && abs(dy) > 0) {
                return if (dy > 0) MacroStep.ACTION_SCROLL_FORWARD else MacroStep.ACTION_SCROLL_BACKWARD
            }
            if (abs(dx) > 0) {
                return if (dx > 0) MacroStep.ACTION_SCROLL_RIGHT else MacroStep.ACTION_SCROLL_LEFT
            }
        }

        val from = event.fromIndex
        val to = event.toIndex
        if (from >= 0 && to >= 0 && to != from) {
            return if (to > from) MacroStep.ACTION_SCROLL_FORWARD else MacroStep.ACTION_SCROLL_BACKWARD
        }
        return null
    }

    private fun calculateDelay(now: Long): Long {
        val delay = if (lastStepEventTime == 0L) 350L else (now - lastStepEventTime).coerceIn(35L, 12_000L)
        lastStepEventTime = now
        return delay
    }

    private fun addRecordedStep(step: MacroStep) {
        recordedSteps.add(step)
        overlayRecorder?.updateCounter(recordedSteps.size)
    }

    private fun compactSteps(input: List<MacroStep>): List<MacroStep> {
        if (input.isEmpty()) return emptyList()
        val output = mutableListOf<MacroStep>()
        for (step in input) {
            val last = output.lastOrNull()
            val duplicateClick = last != null &&
                step.type == MacroStep.TYPE_TAP &&
                last.type == MacroStep.TYPE_TAP &&
                step.viewId.isNotBlank() &&
                step.viewId == last.viewId &&
                step.delayBeforeMs < 120L
            if (!duplicateClick) output.add(step)
        }
        return output
    }

    private fun runMacro(macroId: Long) {
        val macro = repository.getById(macroId)
        if (macro == null) {
            toast("لم يتم العثور على المهمة")
            return
        }
        if (macro.steps.isEmpty()) {
            toast("هذه المهمة لا تحتوي على خطوات مسجلة")
            return
        }

        stopRecording(save = false)
        isRunning = true
        configureServiceForRunning(macro.targetPackage)
        statusOverlay?.show("RUN\n0/${macro.steps.size}", onStop = { stopRunning() })
        toast("بدء تنفيذ: ${macro.name}")
        mainHandler.postDelayed({ runStepsSequentially(macro.steps, index = 0) }, 450L)
    }

    private fun stopRunning() {
        if (!isRunning) return
        isRunning = false
        statusOverlay?.remove()
        configureServiceForIdle()
        toast("تم إيقاف التنفيذ")
    }

    private fun runStepsSequentially(steps: List<MacroStep>, index: Int) {
        if (!isRunning) return
        if (index >= steps.size) {
            statusOverlay?.update("OK\n${steps.size}/${steps.size}")
            mainHandler.postDelayed({ statusOverlay?.remove() }, 700L)
            isRunning = false
            configureServiceForIdle()
            toast("تم تنفيذ المهمة")
            return
        }

        val step = steps[index]
        statusOverlay?.update("RUN\n${index + 1}/${steps.size}")
        mainHandler.postDelayed({
            if (!isRunning) return@postDelayed
            executeStep(step) {
                runStepsSequentially(steps, index + 1)
            }
        }, step.delayBeforeMs.coerceIn(20L, 12_000L))
    }

    private fun executeStep(step: MacroStep, onCompleted: () -> Unit) {
        when (step.type) {
            MacroStep.TYPE_LAUNCH -> {
                if (step.packageName.isNotBlank()) launchTargetPackage(step.packageName)
                mainHandler.postDelayed(onCompleted, 520L)
            }
            MacroStep.TYPE_WAIT -> mainHandler.postDelayed(onCompleted, step.delayBeforeMs.coerceIn(80L, 4_000L))
            MacroStep.TYPE_TEXT -> performTextStep(step, onCompleted)
            MacroStep.TYPE_SWIPE -> performScrollOrSwipe(step, onCompleted)
            MacroStep.TYPE_LONG_TAP -> performClickStep(step, longClick = true, onCompleted = onCompleted)
            else -> performClickStep(step, longClick = false, onCompleted = onCompleted)
        }
    }

    private fun performClickStep(step: MacroStep, longClick: Boolean, onCompleted: () -> Unit) {
        val node = findBestNode(step)
        val performed = node?.let {
            val action = if (longClick) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            runCatching { it.performAction(action) }.getOrDefault(false)
        } ?: false
        node?.recycleSafely()

        if (performed) {
            mainHandler.postDelayed(onCompleted, if (longClick) 280L else 120L)
        } else {
            dispatchGestureStep(step, onCompleted, onCompleted)
        }
    }

    private fun performScrollOrSwipe(step: MacroStep, onCompleted: () -> Unit) {
        if (step.semanticAction == MacroStep.ACTION_SCROLL_LEFT || step.semanticAction == MacroStep.ACTION_SCROLL_RIGHT) {
            dispatchGestureStep(step, onCompleted, onCompleted)
            return
        }

        val node = findBestScrollableNode(step) ?: findBestNode(step)
        val action = when (step.semanticAction) {
            MacroStep.ACTION_SCROLL_BACKWARD -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        }
        val performed = node?.let { runCatching { it.performAction(action) }.getOrDefault(false) } ?: false
        node?.recycleSafely()

        if (performed) {
            mainHandler.postDelayed(onCompleted, 260L)
        } else {
            dispatchGestureStep(step, onCompleted, onCompleted)
        }
    }

    private fun performTextStep(step: MacroStep, onCompleted: () -> Unit) {
        val text = step.text
        if (text.isBlank()) {
            onCompleted()
            return
        }

        val node = findBestNode(step) ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditableNode(rootInActiveWindow)
        val applied = node?.let {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            runCatching { it.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        } ?: false
        node?.recycleSafely()

        if (applied) {
            mainHandler.postDelayed(onCompleted, 180L)
        } else {
            dispatchGestureStep(
                step = step.copy(type = MacroStep.TYPE_TAP, durationMs = 55L),
                onCompleted = { mainHandler.postDelayed(onCompleted, 180L) },
                onCancelled = { mainHandler.postDelayed(onCompleted, 180L) }
            )
        }
    }

    private fun findBestNode(step: MacroStep): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (step.viewId.isNotBlank()) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(step.viewId) }.getOrDefault(emptyList())
            val byId = matches.maxByOrNull { it.matchScore(step) }
            if (byId != null && byId.matchScore(step) >= 60) return byId
            matches.forEach { if (it !== byId) it.recycleSafely() }
        }
        return root.findBestByScore(step, minScore = 45)
    }

    private fun findBestScrollableNode(step: MacroStep): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return root.findBestByScore(step, minScore = 30, requireScrollable = true)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && root.isEnabled) return AccessibilityNodeInfo.obtain(root)
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val result = findEditableNode(child)
            child.recycleSafely()
            if (result != null) return result
        }
        return null
    }

    private fun dispatchGestureStep(
        step: MacroStep,
        onCompleted: () -> Unit,
        onCancelled: () -> Unit
    ) {
        val (sx, sy) = scaledPoint(step.startX, step.startY, step)
        val (ex, ey) = scaledPoint(step.endX, step.endY, step)
        val path = Path().apply {
            moveTo(sx, sy)
            if (step.type == MacroStep.TYPE_SWIPE) {
                lineTo(ex, ey)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs.coerceAtLeast(1L)))
            .build()

        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                onCompleted()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                super.onCancelled(gestureDescription)
                onCancelled()
            }
        }, mainHandler)
        if (!accepted) mainHandler.postDelayed(onCancelled, 120L)
    }

    private fun scaledPoint(x: Float, y: Float, step: MacroStep): Pair<Float, Float> {
        val metrics = resources.displayMetrics
        if (step.screenWidth <= 0 || step.screenHeight <= 0) return x to y
        val scaledX = x * metrics.widthPixels / step.screenWidth.toFloat()
        val scaledY = y * metrics.heightPixels / step.screenHeight.toFloat()
        return scaledX.coerceIn(1f, metrics.widthPixels - 1f) to scaledY.coerceIn(1f, metrics.heightPixels - 1f)
    }

    private fun launchTargetPackage(targetPackage: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)
        if (launchIntent == null) {
            toast("لم أستطع فتح التطبيق: $targetPackage")
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        startActivity(launchIntent)
    }

    private fun AccessibilityEvent.safeEventTime(): Long {
        return if (eventTime > 0L) eventTime else SystemClock.uptimeMillis()
    }

    private fun AccessibilityNodeInfo.bestActionNode(): AccessibilityNodeInfo {
        var current = AccessibilityNodeInfo.obtain(this)
        var depth = 0
        while (depth < 4) {
            if (current.isClickable || current.isLongClickable || current.isScrollable || current.isEditable) return current
            val parent = current.parent ?: return current
            current.recycleSafely()
            current = parent
            depth++
        }
        return current
    }

    private fun AccessibilityNodeInfo.boundsRect(): Rect {
        val rect = Rect()
        getBoundsInScreen(rect)
        return rect
    }

    private fun AccessibilityNodeInfo.selectorKey(packageName: String): String {
        val rect = boundsRect()
        return listOf(
            packageName,
            viewIdResourceName.orEmpty(),
            className?.toString().orEmpty(),
            text?.toString().orEmpty().take(60),
            contentDescription?.toString().orEmpty().take(60),
            rect.left / 8,
            rect.top / 8,
            rect.right / 8,
            rect.bottom / 8
        ).joinToString("|")
    }

    private fun AccessibilityNodeInfo.findBestByScore(
        step: MacroStep,
        minScore: Int,
        requireScrollable: Boolean = false
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE

        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser || !node.isEnabled) return
            if (!requireScrollable || node.isScrollable) {
                val score = node.matchScore(step)
                if (score > bestScore) {
                    best?.recycleSafely()
                    best = AccessibilityNodeInfo.obtain(node)
                    bestScore = score
                }
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                visit(child)
                child.recycleSafely()
            }
        }

        visit(this)
        return if (bestScore >= minScore) best else {
            best?.recycleSafely()
            null
        }
    }

    private fun AccessibilityNodeInfo.matchScore(step: MacroStep): Int {
        val rect = boundsRect()
        var score = 0
        if (step.viewId.isNotBlank() && viewIdResourceName == step.viewId) score += 100
        if (step.className.isNotBlank() && className?.toString() == step.className) score += 18
        if (step.nodeText.isNotBlank() && text?.toString() == step.nodeText) score += 42
        if (step.contentDescription.isNotBlank() && contentDescription?.toString() == step.contentDescription) score += 42
        if (step.packageName.isNotBlank() && packageName?.toString() == step.packageName) score += 10

        if (step.boundsRight > step.boundsLeft && step.boundsBottom > step.boundsTop) {
            val recordedCenterX = (step.boundsLeft + step.boundsRight) / 2f
            val recordedCenterY = (step.boundsTop + step.boundsBottom) / 2f
            val currentCenterX = rect.centerX().toFloat()
            val currentCenterY = rect.centerY().toFloat()
            val dx = abs(recordedCenterX - currentCenterX)
            val dy = abs(recordedCenterY - currentCenterY)
            val maxDim = max(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels).toFloat()
            val distanceScore = (30f * (1f - min(1f, (dx + dy) / maxDim))).toInt()
            score += distanceScore
            val recordedW = step.boundsRight - step.boundsLeft
            val recordedH = step.boundsBottom - step.boundsTop
            if (abs(recordedW - rect.width()) < max(12, recordedW / 4) && abs(recordedH - rect.height()) < max(12, recordedH / 4)) {
                score += 10
            }
        }
        if ((step.type == MacroStep.TYPE_TAP || step.type == MacroStep.TYPE_LONG_TAP) && isClickable) score += 12
        if (step.type == MacroStep.TYPE_SWIPE && isScrollable) score += 18
        if (step.type == MacroStep.TYPE_TEXT && isEditable) score += 30
        return score
    }

    private fun AccessibilityNodeInfo.recycleSafely() {
        runCatching { recycle() }
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    private data class Quad(val sx: Float, val sy: Float, val ex: Float, val ey: Float)

    companion object {
        const val ACTION_START_RECORDING = "com.alomessi.autoflow.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.alomessi.autoflow.STOP_RECORDING"
        const val ACTION_RUN_MACRO = "com.alomessi.autoflow.RUN_MACRO"
        const val ACTION_STOP_RUNNING = "com.alomessi.autoflow.STOP_RUNNING"
        const val EXTRA_MACRO_ID = "extra_macro_id"
        const val EXTRA_MACRO_NAME = "extra_macro_name"
        const val EXTRA_TARGET_PACKAGE = "extra_target_package"
        private const val MAX_SELECTOR_TEXT = 160
        var instance: AutoFlowAccessibilityService? = null
            private set
    }
}
