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

class AutoFlowAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: MacroRepository
    private var overlayRecorder: OverlayRecorder? = null
    private var statusOverlay: FloatingStatusOverlay? = null
    private var currentMacro: Macro? = null
    private val recordedSteps = mutableListOf<MacroStep>()
    private var receiverRegistered = false
    private var isRecording = false

    private var lastStepEventTime = 0L
    private var lastTapX = -1f
    private var lastTapY = -1f
    private var lastTapTime = 0L
    private var lastScrollDirection = ""
    private var lastScrollTime = 0L
    private var lastTextX = -1f
    private var lastTextY = -1f
    private var lastTextTime = 0L

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_START_RECORDING -> startRecording(intent)
                ACTION_STOP_RECORDING -> stopRecording(save = true)
                ACTION_RUN_MACRO -> runMacro(intent.getLongExtra(EXTRA_MACRO_ID, -1L))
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
        if (!isRecording || event == null) return
        recordAccessibilityEvent(event)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(commandReceiver) }
            receiverRegistered = false
        }
        stopRecording(save = false)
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
        info.flags = 0
        info.notificationTimeout = 250L
        info.packageNames = null
        serviceInfo = info
    }

    private fun configureServiceForRecording(targetPackage: String) {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.notificationTimeout = 180L
        info.packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        serviceInfo = info
    }

    private fun configureServiceForRunning(targetPackage: String) {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        info.notificationTimeout = 250L
        info.packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        serviceInfo = info
    }

    private fun startRecording(intent: Intent) {
        stopRecording(save = false)
        statusOverlay?.remove()

        val id = intent.getLongExtra(EXTRA_MACRO_ID, System.currentTimeMillis())
        val name = intent.getStringExtra(EXTRA_MACRO_NAME).orEmpty().ifBlank { "مهمة جديدة" }
        val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
        currentMacro = Macro(id, name, targetPackage, System.currentTimeMillis(), emptyList())
        recordedSteps.clear()
        resetRecordingState()
        configureServiceForRecording(targetPackage)
        isRecording = true

        if (targetPackage.isNotBlank()) {
            launchTargetPackage(targetPackage)
        }

        mainHandler.postDelayed({
            overlayRecorder?.remove()
            overlayRecorder = OverlayRecorder(
                service = this,
                onStop = { stopRecording(save = true) }
            ).also {
                it.show()
                it.updateCounter(0)
            }
            toast("بدأ التسجيل الخفيف بدون طبقة تجميد")
        }, 650L)
    }

    private fun stopRecording(save: Boolean) {
        isRecording = false
        overlayRecorder?.remove()
        overlayRecorder = null
        val macro = currentMacro
        if (save && macro != null) {
            val finalMacro = macro.copy(steps = recordedSteps.toList())
            repository.upsert(finalMacro)
            toast("تم حفظ المهمة: ${finalMacro.steps.size} خطوة")
        }
        currentMacro = null
        recordedSteps.clear()
        resetRecordingState()
        configureServiceForIdle()
    }

    private fun resetRecordingState() {
        lastStepEventTime = 0L
        lastTapX = -1f
        lastTapY = -1f
        lastTapTime = 0L
        lastScrollDirection = ""
        lastScrollTime = 0L
        lastTextX = -1f
        lastTextY = -1f
        lastTextTime = 0L
    }

    private fun recordAccessibilityEvent(event: AccessibilityEvent) {
        val macro = currentMacro ?: return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName == applicationContext.packageName) return
        if (macro.targetPackage.isNotBlank() && packageName != macro.targetPackage) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordClick(event)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> recordScroll(event)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> recordTextChange(event)
        }
    }

    private fun recordClick(event: AccessibilityEvent) {
        val source = event.source ?: return
        try {
            val rect = Rect()
            source.getBoundsInScreen(rect)
            if (rect.width() <= 2 || rect.height() <= 2) return
            val x = rect.centerX().toFloat()
            val y = rect.centerY().toFloat()
            val now = SystemClock.uptimeMillis()

            if (now - lastTapTime < 300L && abs(x - lastTapX) < 14f && abs(y - lastTapY) < 14f) return

            lastTapX = x
            lastTapY = y
            lastTapTime = now

            addRecordedStep(
                MacroStep(
                    type = MacroStep.TYPE_TAP,
                    startX = x,
                    startY = y,
                    endX = x,
                    endY = y,
                    durationMs = 65L,
                    delayBeforeMs = calculateDelay(now)
                )
            )
        } finally {
            source.recycleSafely()
        }
    }

    private fun recordTextChange(event: AccessibilityEvent) {
        val text = event.text.joinToString(separator = "").trim()
        if (text.isBlank() || text.length > 200) return

        val source = event.source ?: return
        try {
            val rect = Rect()
            source.getBoundsInScreen(rect)
            if (rect.width() <= 2 || rect.height() <= 2) return
            val x = rect.centerX().toFloat()
            val y = rect.centerY().toFloat()
            val now = SystemClock.uptimeMillis()

            val lastIndex = recordedSteps.lastIndex
            val canMerge = lastIndex >= 0 &&
                recordedSteps[lastIndex].type == MacroStep.TYPE_TEXT &&
                now - lastTextTime < 1600L &&
                abs(x - lastTextX) < 80f &&
                abs(y - lastTextY) < 80f

            if (canMerge) {
                recordedSteps[lastIndex] = recordedSteps[lastIndex].copy(
                    startX = x,
                    startY = y,
                    endX = x,
                    endY = y,
                    text = text
                )
            } else {
                addRecordedStep(
                    MacroStep(
                        type = MacroStep.TYPE_TEXT,
                        startX = x,
                        startY = y,
                        endX = x,
                        endY = y,
                        durationMs = 1L,
                        delayBeforeMs = calculateDelay(now),
                        text = text
                    )
                )
            }
            lastTextX = x
            lastTextY = y
            lastTextTime = now
            overlayRecorder?.updateCounter(recordedSteps.size)
        } finally {
            source.recycleSafely()
        }
    }

    private fun recordScroll(event: AccessibilityEvent) {
        val now = SystemClock.uptimeMillis()
        val direction = detectScrollDirection(event) ?: return

        if (direction == lastScrollDirection && now - lastScrollTime < 700L) return
        lastScrollDirection = direction
        lastScrollTime = now

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        val centerX = width * 0.50f
        val centerY = height * 0.52f
        val verticalDelta = (height * 0.28f).coerceAtLeast(260f)
        val horizontalDelta = (width * 0.28f).coerceAtLeast(220f)

        val step = when (direction) {
            DIR_SCROLL_DOWN_CONTENT -> MacroStep(
                type = MacroStep.TYPE_SWIPE,
                startX = centerX,
                startY = centerY + verticalDelta,
                endX = centerX,
                endY = centerY - verticalDelta,
                durationMs = 420L,
                delayBeforeMs = calculateDelay(now)
            )
            DIR_SCROLL_UP_CONTENT -> MacroStep(
                type = MacroStep.TYPE_SWIPE,
                startX = centerX,
                startY = centerY - verticalDelta,
                endX = centerX,
                endY = centerY + verticalDelta,
                durationMs = 420L,
                delayBeforeMs = calculateDelay(now)
            )
            DIR_SCROLL_RIGHT_CONTENT -> MacroStep(
                type = MacroStep.TYPE_SWIPE,
                startX = centerX + horizontalDelta,
                startY = centerY,
                endX = centerX - horizontalDelta,
                endY = centerY,
                durationMs = 420L,
                delayBeforeMs = calculateDelay(now)
            )
            DIR_SCROLL_LEFT_CONTENT -> MacroStep(
                type = MacroStep.TYPE_SWIPE,
                startX = centerX - horizontalDelta,
                startY = centerY,
                endX = centerX + horizontalDelta,
                endY = centerY,
                durationMs = 420L,
                delayBeforeMs = calculateDelay(now)
            )
            else -> return
        }
        addRecordedStep(step)
    }

    private fun detectScrollDirection(event: AccessibilityEvent): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dy = event.scrollDeltaY
            val dx = event.scrollDeltaX
            if (abs(dy) >= abs(dx) && abs(dy) > 0) {
                return if (dy > 0) DIR_SCROLL_DOWN_CONTENT else DIR_SCROLL_UP_CONTENT
            }
            if (abs(dx) > 0) {
                return if (dx > 0) DIR_SCROLL_RIGHT_CONTENT else DIR_SCROLL_LEFT_CONTENT
            }
        }

        val from = event.fromIndex
        val to = event.toIndex
        if (from >= 0 && to >= 0 && to != from) {
            return if (to > from) DIR_SCROLL_DOWN_CONTENT else DIR_SCROLL_UP_CONTENT
        }
        val scrollY = event.scrollY
        val scrollX = event.scrollX
        if (scrollY > 0) return DIR_SCROLL_DOWN_CONTENT
        if (scrollX > 0) return DIR_SCROLL_RIGHT_CONTENT
        return null
    }

    private fun calculateDelay(now: Long): Long {
        val delay = if (lastStepEventTime == 0L) 450L else (now - lastStepEventTime).coerceIn(90L, 10_000L)
        lastStepEventTime = now
        return delay
    }

    private fun addRecordedStep(step: MacroStep) {
        recordedSteps.add(step)
        overlayRecorder?.updateCounter(recordedSteps.size)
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

        isRecording = false
        overlayRecorder?.remove()
        currentMacro = null
        recordedSteps.clear()
        resetRecordingState()
        configureServiceForRunning(macro.targetPackage)

        if (macro.targetPackage.isNotBlank()) {
            launchTargetPackage(macro.targetPackage)
        }

        statusOverlay?.show("RUN\n0/${macro.steps.size}")
        toast("بدء تنفيذ: ${macro.name}")
        mainHandler.postDelayed({ runStepsSequentially(macro.steps, index = 0) }, 1200L)
    }

    private fun runStepsSequentially(steps: List<MacroStep>, index: Int) {
        if (index >= steps.size) {
            statusOverlay?.update("OK\n${steps.size}/${steps.size}")
            mainHandler.postDelayed({ statusOverlay?.remove() }, 700L)
            configureServiceForIdle()
            toast("تم تنفيذ المهمة")
            return
        }

        statusOverlay?.update("RUN\n${index + 1}/${steps.size}")
        val step = steps[index]
        mainHandler.postDelayed({
            if (step.type == MacroStep.TYPE_TEXT) {
                performTextStep(
                    step = step,
                    onCompleted = { runStepsSequentially(steps, index + 1) }
                )
            } else {
                dispatchStep(
                    step = step,
                    onCompleted = { runStepsSequentially(steps, index + 1) },
                    onCancelled = { runStepsSequentially(steps, index + 1) }
                )
            }
        }, step.delayBeforeMs.coerceAtLeast(80L))
    }

    private fun performTextStep(step: MacroStep, onCompleted: () -> Unit) {
        val text = step.text
        if (text.isBlank()) {
            onCompleted()
            return
        }

        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findEditableNode(rootInActiveWindow)

        val applied = focused?.let { node ->
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
        } ?: false

        if (applied) {
            mainHandler.postDelayed(onCompleted, 180L)
        } else {
            dispatchStep(
                step = step.copy(type = MacroStep.TYPE_TAP, durationMs = 65L),
                onCompleted = { mainHandler.postDelayed(onCompleted, 180L) },
                onCancelled = { mainHandler.postDelayed(onCompleted, 180L) }
            )
        }
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && root.isEnabled) return root
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val result = findEditableNode(child)
            if (result != null) return result
        }
        return null
    }

    private fun dispatchStep(
        step: MacroStep,
        onCompleted: () -> Unit,
        onCancelled: () -> Unit
    ) {
        val path = Path().apply {
            moveTo(step.startX, step.startY)
            if (step.type == MacroStep.TYPE_SWIPE) {
                lineTo(step.endX, step.endY)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs.coerceAtLeast(1L)))
            .build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                super.onCompleted(gestureDescription)
                onCompleted()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                super.onCancelled(gestureDescription)
                onCancelled()
            }
        }, mainHandler)
    }

    private fun launchTargetPackage(targetPackage: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)
        if (launchIntent == null) {
            toast("لم أستطع فتح التطبيق: $targetPackage")
            return
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
    }

    private fun AccessibilityNodeInfo.recycleSafely() {
        runCatching { recycle() }
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        const val ACTION_START_RECORDING = "com.alomessi.autoflow.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.alomessi.autoflow.STOP_RECORDING"
        const val ACTION_RUN_MACRO = "com.alomessi.autoflow.RUN_MACRO"
        const val EXTRA_MACRO_ID = "macro_id"
        const val EXTRA_MACRO_NAME = "macro_name"
        const val EXTRA_TARGET_PACKAGE = "target_package"

        private const val DIR_SCROLL_DOWN_CONTENT = "scroll_content_down"
        private const val DIR_SCROLL_UP_CONTENT = "scroll_content_up"
        private const val DIR_SCROLL_RIGHT_CONTENT = "scroll_content_right"
        private const val DIR_SCROLL_LEFT_CONTENT = "scroll_content_left"

        @Volatile
        var instance: AutoFlowAccessibilityService? = null
            private set
    }
}
