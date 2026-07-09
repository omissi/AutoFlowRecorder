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
import com.alomessi.autoflow.data.NodeSelector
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
    private var lastTextSignature = ""
    private var lastTextTime = 0L
    private var lastScrollSignature = ""
    private var lastScrollTime = 0L
    private var lastProgressSignature = ""
    private var lastProgressTime = 0L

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

    private fun baseServiceInfo(): AccessibilityServiceInfo {
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
        info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        info.notificationTimeout = 18L
        info.packageNames = null
        return info
    }

    private fun configureServiceForIdle() {
        serviceInfo = baseServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED
            notificationTimeout = 120L
        }
    }

    private fun configureServiceForRecording(targetPackage: String) {
        serviceInfo = baseServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_LONG_CLICKED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SELECTED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            notificationTimeout = 18L
            packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        }
    }

    private fun configureServiceForRunning(targetPackage: String) {
        serviceInfo = baseServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED
            notificationTimeout = 35L
            packageNames = if (targetPackage.isBlank()) null else arrayOf(targetPackage)
        }
    }

    private fun startRecording(intent: Intent) {
        stopRunning()
        stopRecording(save = false)
        overlayRecorder?.remove()
        statusOverlay?.remove()

        val id = intent.getLongExtra(EXTRA_MACRO_ID, System.currentTimeMillis())
        val name = intent.getStringExtra(EXTRA_MACRO_NAME).orEmpty().ifBlank { "مهمة جديدة" }
        val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
        currentMacro = Macro(id, name, targetPackage, System.currentTimeMillis(), emptyList())
        recordedSteps.clear()
        resetRecordingState()
        configureServiceForRecording(targetPackage)
        isRecording = true

        if (targetPackage.isNotBlank()) launchTargetPackage(targetPackage)

        mainHandler.postDelayed({
            overlayRecorder = OverlayRecorder(
                service = this,
                onStop = { stopRecording(save = true) }
            ).also {
                it.show()
                it.updateCounter(0)
            }
            toast("بدأ تسجيل V8 الهجين: ذكي + إحداثيات + انتظار الشاشات")
        }, 450L)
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
        if (!isRunning) configureServiceForIdle()
    }

    private fun resetRecordingState() {
        lastStepEventTime = 0L
        lastTextSignature = ""
        lastTextTime = 0L
        lastScrollSignature = ""
        lastScrollTime = 0L
        lastProgressSignature = ""
        lastProgressTime = 0L
    }

    private fun recordAccessibilityEvent(event: AccessibilityEvent) {
        val macro = currentMacro ?: return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName == applicationContext.packageName) return
        if (macro.targetPackage.isNotBlank() && packageName != macro.targetPackage) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordTapLikeEvent(event, packageName, longTap = false)
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> recordTapLikeEvent(event, packageName, longTap = true)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> recordScrollOrProgress(event, packageName)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> recordTextChange(event, packageName)
            AccessibilityEvent.TYPE_VIEW_SELECTED -> recordSelectedOrProgress(event, packageName)
        }
    }

    private fun recordTapLikeEvent(event: AccessibilityEvent, packageName: String, longTap: Boolean) {
        val source = event.source ?: return
        val sourceRect = source.safeBounds()
        val node = if (sourceRect.isUseful()) source else (findClickableAncestor(source) ?: source)
        val rect = node.safeBounds()
        if (!rect.isUseful()) return

        val now = event.eventTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
        val selector = selectorFromNode(node, packageName)
        val type = if (longTap) MacroStep.TYPE_LONG_TAP else MacroStep.TYPE_TAP
        addRecordedStep(
            MacroStep(
                type = type,
                startX = rect.centerX().toFloat(),
                startY = rect.centerY().toFloat(),
                endX = rect.centerX().toFloat(),
                endY = rect.centerY().toFloat(),
                durationMs = if (longTap) 650L else 70L,
                delayBeforeMs = calculateDelay(now),
                selector = selector,
                description = selector.humanLabel().ifBlank { if (longTap) "Long tap" else "Tap" }
            )
        )
    }

    private fun recordTextChange(event: AccessibilityEvent, packageName: String) {
        val source = event.source ?: return
        val target = findEditableAncestor(source) ?: source
        val rect = target.safeBounds()
        if (!rect.isUseful()) return

        val text = event.text.joinToString(separator = "").trim().take(400)
        if (text.isBlank()) return

        val selector = selectorFromNode(target, packageName)
        val signature = selector.signature()
        val now = event.eventTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()

        val lastIndex = recordedSteps.lastIndex
        val canMerge = lastIndex >= 0 &&
            recordedSteps[lastIndex].type == MacroStep.TYPE_TEXT &&
            signature == lastTextSignature &&
            now - lastTextTime < 2000L

        if (canMerge) {
            recordedSteps[lastIndex] = recordedSteps[lastIndex].copy(
                text = text,
                selector = selector,
                description = "Text: ${text.take(28)}"
            )
        } else {
            addRecordedStep(
                MacroStep(
                    type = MacroStep.TYPE_TEXT,
                    startX = rect.centerX().toFloat(),
                    startY = rect.centerY().toFloat(),
                    endX = rect.centerX().toFloat(),
                    endY = rect.centerY().toFloat(),
                    durationMs = 1L,
                    delayBeforeMs = calculateDelay(now),
                    text = text,
                    selector = selector,
                    description = "Text: ${text.take(28)}"
                )
            )
        }
        lastTextSignature = signature
        lastTextTime = now
        overlayRecorder?.updateCounter(recordedSteps.size)
    }

    private fun recordSelectedOrProgress(event: AccessibilityEvent, packageName: String) {
        val source = event.source ?: return
        val rangeInfo = source.rangeInfo
        if (rangeInfo != null) {
            recordProgress(source, rangeInfo.current, event.eventTime, packageName)
            return
        }
        recordTapLikeEvent(event, packageName, longTap = false)
    }

    private fun recordScrollOrProgress(event: AccessibilityEvent, packageName: String) {
        val source = event.source ?: return
        val rangeInfo = source.rangeInfo
        if (rangeInfo != null) {
            recordProgress(source, rangeInfo.current, event.eventTime, packageName)
            return
        }
        recordScroll(event, packageName)
    }

    private fun recordProgress(node: AccessibilityNodeInfo, value: Float, eventTime: Long, packageName: String) {
        val rect = node.safeBounds()
        if (!rect.isUseful()) return
        val selector = selectorFromNode(node, packageName)
        val now = eventTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
        val signature = selector.signature()
        val lastIndex = recordedSteps.lastIndex
        val canReplace = lastIndex >= 0 &&
            recordedSteps[lastIndex].type == MacroStep.TYPE_PROGRESS &&
            lastProgressSignature == signature &&
            now - lastProgressTime < 500L
        val step = MacroStep(
            type = MacroStep.TYPE_PROGRESS,
            startX = rect.left + rect.width() * 0.15f,
            startY = rect.centerY().toFloat(),
            endX = rect.centerX().toFloat(),
            endY = rect.centerY().toFloat(),
            durationMs = 220L,
            delayBeforeMs = calculateDelay(now),
            selector = selector,
            progressValue = value,
            description = "Progress ${value.toInt()}"
        )
        if (canReplace) recordedSteps[lastIndex] = step else addRecordedStep(step)
        lastProgressSignature = signature
        lastProgressTime = now
        overlayRecorder?.updateCounter(recordedSteps.size)
    }

    private fun recordScroll(event: AccessibilityEvent, packageName: String) {
        val source = event.source ?: return
        val target = findScrollableAncestor(source) ?: source
        val rect = target.safeBounds().takeIf { it.isUseful() } ?: fullScreenRect()
        val direction = detectScrollDirection(event) ?: return
        val selector = selectorFromNode(target, packageName)
        val now = event.eventTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
        val signature = "${selector.signature()}-$direction"

        val swipe = buildSwipeStep(rect, direction, selector, calculateDelay(now))
        val lastIndex = recordedSteps.lastIndex
        val canCompress = lastIndex >= 0 &&
            recordedSteps[lastIndex].type == MacroStep.TYPE_SWIPE &&
            signature == lastScrollSignature &&
            now - lastScrollTime < 230L

        if (canCompress) {
            val old = recordedSteps[lastIndex]
            recordedSteps[lastIndex] = old.copy(
                repeatCount = (old.repeatCount + 1).coerceAtMost(12),
                durationMs = (old.durationMs + 60L).coerceAtMost(900L),
                description = swipe.description
            )
        } else {
            addRecordedStep(swipe)
        }
        lastScrollSignature = signature
        lastScrollTime = now
        overlayRecorder?.updateCounter(recordedSteps.size)
    }

    private fun detectScrollDirection(event: AccessibilityEvent): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dy = event.scrollDeltaY
            val dx = event.scrollDeltaX
            if (abs(dy) >= abs(dx) && abs(dy) > 0) {
                return if (dy > 0) MacroStep.DIR_FORWARD else MacroStep.DIR_BACKWARD
            }
            if (abs(dx) > 0) {
                return if (dx > 0) MacroStep.DIR_RIGHT else MacroStep.DIR_LEFT
            }
        }
        val from = event.fromIndex
        val to = event.toIndex
        if (from >= 0 && to >= 0 && to != from) {
            return if (to > from) MacroStep.DIR_FORWARD else MacroStep.DIR_BACKWARD
        }
        return null
    }

    private fun buildSwipeStep(rect: Rect, direction: String, selector: NodeSelector, delay: Long): MacroStep {
        val left = rect.left.toFloat()
        val right = rect.right.toFloat()
        val top = rect.top.toFloat()
        val bottom = rect.bottom.toFloat()
        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        val width = max(1f, right - left)
        val height = max(1f, bottom - top)
        val vertical = min(height * 0.42f, 520f).coerceAtLeast(160f)
        val horizontal = min(width * 0.42f, 460f).coerceAtLeast(140f)

        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        when (direction) {
            MacroStep.DIR_FORWARD -> {
                startX = cx; startY = (cy + vertical).coerceAtMost(bottom - 18f)
                endX = cx; endY = (cy - vertical).coerceAtLeast(top + 18f)
            }
            MacroStep.DIR_BACKWARD -> {
                startX = cx; startY = (cy - vertical).coerceAtLeast(top + 18f)
                endX = cx; endY = (cy + vertical).coerceAtMost(bottom - 18f)
            }
            MacroStep.DIR_RIGHT -> {
                startX = (cx + horizontal).coerceAtMost(right - 18f); startY = cy
                endX = (cx - horizontal).coerceAtLeast(left + 18f); endY = cy
            }
            else -> {
                startX = (cx - horizontal).coerceAtLeast(left + 18f); startY = cy
                endX = (cx + horizontal).coerceAtMost(right - 18f); endY = cy
            }
        }
        return MacroStep(
            type = MacroStep.TYPE_SWIPE,
            startX = startX,
            startY = startY,
            endX = endX,
            endY = endY,
            durationMs = 360L,
            delayBeforeMs = delay,
            selector = selector,
            direction = direction,
            description = "Scroll $direction"
        )
    }

    private fun calculateDelay(now: Long): Long {
        val delay = if (lastStepEventTime == 0L) 650L else (now - lastStepEventTime).coerceIn(50L, 18_000L)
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

        stopRecording(save = false)
        isRunning = true
        configureServiceForRunning(macro.targetPackage)
        if (macro.targetPackage.isNotBlank()) launchTargetPackage(macro.targetPackage)

        statusOverlay?.show("RUN\n0/${macro.steps.size}")
        toast("بدء تنفيذ: ${macro.name}")
        mainHandler.postDelayed({ runStepsSequentially(macro.steps, index = 0) }, 1000L)
    }

    private fun stopRunning() {
        if (!isRunning) return
        isRunning = false
        statusOverlay?.remove()
        mainHandler.removeCallbacksAndMessages(null)
        configureServiceForIdle()
        toast("تم إيقاف التنفيذ")
    }

    private fun runStepsSequentially(steps: List<MacroStep>, index: Int) {
        if (!isRunning) return
        if (index >= steps.size) {
            statusOverlay?.update("OK\n${steps.size}/${steps.size}")
            mainHandler.postDelayed({
                statusOverlay?.remove()
                isRunning = false
                configureServiceForIdle()
                toast("تم تنفيذ المهمة")
            }, 700L)
            return
        }

        val step = steps[index]
        statusOverlay?.update("RUN\n${index + 1}/${steps.size}")
        mainHandler.postDelayed({
            if (!isRunning) return@postDelayed
            executeStepSmartly(
                step = step,
                onDone = { mainHandler.postDelayed({ runStepsSequentially(steps, index + 1) }, 80L) }
            )
        }, step.delayBeforeMs.coerceAtLeast(45L))
    }

    private fun executeStepSmartly(step: MacroStep, onDone: () -> Unit) {
        when (step.type) {
            MacroStep.TYPE_TEXT -> performTextStep(step, onDone)
            MacroStep.TYPE_SWIPE -> performScrollStep(step, onDone)
            MacroStep.TYPE_PROGRESS -> performProgressStep(step, onDone)
            MacroStep.TYPE_LONG_TAP -> performTapStep(step, longTap = true, onDone = onDone)
            MacroStep.TYPE_TAP -> performTapStep(step, longTap = false, onDone = onDone)
            MacroStep.TYPE_WAIT -> mainHandler.postDelayed(onDone, step.durationMs.coerceAtLeast(120L))
            else -> onDone()
        }
    }

    private fun performTapStep(step: MacroStep, longTap: Boolean, onDone: () -> Unit) {
        findBestNodeWithRetry(step.selector, timeoutMs = 1200L) { node ->
            val targetPoint = node?.safeBounds()?.takeIf { it.isUseful() }?.let { rect ->
                val old = step.selector.oldBounds()
                if (old.isUseful()) remapPoint(old, rect, step.startX, step.startY)
                else Pair(rect.centerX().toFloat(), rect.centerY().toFloat())
            } ?: Pair(step.startX, step.startY)

            val coordinateStep = step.copy(
                startX = targetPoint.first,
                startY = targetPoint.second,
                endX = targetPoint.first,
                endY = targetPoint.second,
                durationMs = if (longTap) 680L else step.durationMs.coerceIn(35L, 170L)
            )

            val actionNode = node?.let { findClickableAncestor(it) ?: it }
                ?.takeIf { it.isVisibleToUser && it.isEnabled }

            // V8: ننفذ ACTION_CLICK أولًا عندما يكون العنصر واضحًا؛ هذا أدق للأزرار، الملفات، القلوب، القوائم، والمشغلات.
            // إذا لم يدعم العنصر action أو فشل، نرجع مباشرة إلى dispatchGesture على الإحداثيات المحفوظة.
            val actionId = if (longTap) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            val actionWorked = actionNode?.performAction(actionId) == true
            if (actionWorked) {
                mainHandler.postDelayed(onDone, if (longTap) 260L else 125L)
                return@findBestNodeWithRetry
            }

            dispatchCoordinateGesture(
                coordinateStep,
                onCompleted = { mainHandler.postDelayed(onDone, if (longTap) 210L else 115L) },
                onCancelled = { mainHandler.postDelayed(onDone, 100L) }
            )
        }
    }

    private fun performTextStep(step: MacroStep, onDone: () -> Unit) {
        val text = step.text
        if (text.isBlank()) {
            onDone()
            return
        }
        findBestNodeWithRetry(step.selector, timeoutMs = 1300L) { selected ->
            val root = rootInActiveWindow
            val editable = selected?.let { findEditableAncestor(it) }
                ?: root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findEditableNode(root)

            val setText = editable?.let { node ->
                if (!node.isFocused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } == true

            if (setText) mainHandler.postDelayed(onDone, 170L) else performTapStep(
                step.copy(type = MacroStep.TYPE_TAP, durationMs = 70L),
                longTap = false,
                onDone = { mainHandler.postDelayed(onDone, 170L) }
            )
        }
    }

    private fun performProgressStep(step: MacroStep, onDone: () -> Unit) {
        findBestNodeWithRetry(step.selector, timeoutMs = 1200L) { node ->
            val progressSet = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && node != null && !step.progressValue.isNaN()) {
                val args = Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, step.progressValue)
                }
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
            } else false

            if (progressSet) {
                mainHandler.postDelayed(onDone, 190L)
            } else {
                dispatchCoordinateGesture(
                    step.copy(type = MacroStep.TYPE_SWIPE, durationMs = step.durationMs.coerceAtLeast(190L)),
                    onCompleted = { mainHandler.postDelayed(onDone, 120L) },
                    onCancelled = { mainHandler.postDelayed(onDone, 120L) }
                )
            }
        }
    }

    private fun performScrollStep(step: MacroStep, onDone: () -> Unit) {
        findBestNodeWithRetry(step.selector, timeoutMs = 1000L) { node ->
            val root = rootInActiveWindow
            val scrollable = node?.let { findScrollableAncestor(it) } ?: findFirstScrollable(root)
            val currentRect = scrollable?.safeBounds()?.takeIf { it.isUseful() }
            val oldRect = step.selector.oldBounds()
            val mapped = if (currentRect != null && oldRect.isUseful()) {
                val start = remapPoint(oldRect, currentRect, step.startX, step.startY)
                val end = remapPoint(oldRect, currentRect, step.endX, step.endY)
                step.copy(startX = start.first, startY = start.second, endX = end.first, endY = end.second)
            } else step

            runRepeatedSwipeOrScroll(mapped, scrollable, step.repeatCount.coerceAtLeast(1), onDone)
        }
    }

    private fun runRepeatedSwipeOrScroll(step: MacroStep, scrollable: AccessibilityNodeInfo?, remaining: Int, onDone: () -> Unit) {
        if (!isRunning || remaining <= 0) {
            onDone()
            return
        }
        dispatchCoordinateGesture(
            step.copy(type = MacroStep.TYPE_SWIPE, durationMs = step.durationMs.coerceIn(180L, 950L)),
            onCompleted = {
                mainHandler.postDelayed({ runRepeatedSwipeOrScroll(step, scrollable, remaining - 1, onDone) }, 80L)
            },
            onCancelled = {
                val action = when (step.direction) {
                    MacroStep.DIR_BACKWARD -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    MacroStep.DIR_FORWARD -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    MacroStep.DIR_LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    MacroStep.DIR_RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                scrollable?.takeIf { it.isVisibleToUser && it.isEnabled }?.performAction(action)
                mainHandler.postDelayed({ runRepeatedSwipeOrScroll(step, scrollable, remaining - 1, onDone) }, 120L)
            }
        )
    }

    private fun dispatchCoordinateGesture(
        step: MacroStep,
        onCompleted: () -> Unit,
        onCancelled: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            onCancelled()
            return
        }
        val path = Path().apply {
            moveTo(step.startX, step.startY)
            if (step.type == MacroStep.TYPE_SWIPE) lineTo(step.endX, step.endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, step.durationMs.coerceAtLeast(1L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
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

    private fun findBestNodeWithRetry(
        selector: NodeSelector,
        timeoutMs: Long,
        startedAt: Long = SystemClock.uptimeMillis(),
        onResult: (AccessibilityNodeInfo?) -> Unit
    ) {
        val node = findBestNode(rootInActiveWindow, selector)
        if (node != null || SystemClock.uptimeMillis() - startedAt >= timeoutMs) {
            onResult(node)
            return
        }
        mainHandler.postDelayed({ findBestNodeWithRetry(selector, timeoutMs, startedAt, onResult) }, 70L)
    }

    private fun selectorFromNode(node: AccessibilityNodeInfo, packageName: String): NodeSelector {
        val rect = node.safeBounds()
        val parent = node.parent
        val parentRect = parent?.safeBounds() ?: Rect()
        return NodeSelector(
            packageName = packageName,
            viewId = node.viewIdResourceName.orEmpty().take(180),
            text = node.text?.toString().orEmpty().trim().take(140),
            contentDescription = node.contentDescription?.toString().orEmpty().trim().take(140),
            className = node.className?.toString().orEmpty().take(140),
            parentText = parent?.text?.toString().orEmpty().trim().take(140),
            parentContentDescription = parent?.contentDescription?.toString().orEmpty().trim().take(140),
            boundsLeft = rect.left,
            boundsTop = rect.top,
            boundsRight = rect.right,
            boundsBottom = rect.bottom,
            parentBoundsLeft = parentRect.left,
            parentBoundsTop = parentRect.top,
            parentBoundsRight = parentRect.right,
            parentBoundsBottom = parentRect.bottom,
            clickable = node.isClickable,
            scrollable = node.isScrollable,
            editable = node.isEditable,
            selected = node.isSelected,
            enabled = node.isEnabled
        )
    }

    private fun findBestNode(root: AccessibilityNodeInfo?, selector: NodeSelector): AccessibilityNodeInfo? {
        if (root == null) return null
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val score = scoreNode(node, selector)
            if (score > bestScore) {
                bestScore = score
                best = node
            }
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        visit(root)
        return if (bestScore >= selector.minimumMatchScore()) best else null
    }

    private fun scoreNode(node: AccessibilityNodeInfo, selector: NodeSelector): Int {
        var score = 0
        val nodeViewId = node.viewIdResourceName.orEmpty()
        val nodeText = node.text?.toString().orEmpty().trim()
        val nodeDesc = node.contentDescription?.toString().orEmpty().trim()
        val nodeClass = node.className?.toString().orEmpty()
        val parent = node.parent
        val parentText = parent?.text?.toString().orEmpty().trim()
        val parentDesc = parent?.contentDescription?.toString().orEmpty().trim()

        if (selector.viewId.isNotBlank() && nodeViewId == selector.viewId) score += 140
        if (selector.text.isNotBlank() && normalized(nodeText) == normalized(selector.text)) score += 100
        if (selector.contentDescription.isNotBlank() && normalized(nodeDesc) == normalized(selector.contentDescription)) score += 110
        if (selector.parentText.isNotBlank() && normalized(parentText) == normalized(selector.parentText)) score += 24
        if (selector.parentContentDescription.isNotBlank() && normalized(parentDesc) == normalized(selector.parentContentDescription)) score += 24
        if (selector.className.isNotBlank() && nodeClass == selector.className) score += 24
        if (selector.clickable == node.isClickable) score += 6
        if (selector.scrollable == node.isScrollable) score += 6
        if (selector.editable == node.isEditable) score += 6
        if (selector.selected == node.isSelected) score += 4

        val rect = node.safeBounds()
        val old = selector.oldBounds()
        if (old.isUseful() && rect.isUseful()) {
            val dx = abs(rect.centerX() - old.centerX())
            val dy = abs(rect.centerY() - old.centerY())
            val sizeDelta = abs(rect.width() - old.width()) + abs(rect.height() - old.height())
            val overlap = overlapArea(old, rect)
            if (dx < 18 && dy < 18) score += 42 else if (dx < 90 && dy < 90) score += 20 else if (dx < 180 && dy < 180) score += 8
            if (sizeDelta < 40) score += 10 else if (sizeDelta < 140) score += 4
            if (overlap > 0.62f) score += 28 else if (overlap > 0.28f) score += 12
        }
        if (!node.isVisibleToUser || !node.isEnabled) score -= 80
        return score
    }

    private fun overlapArea(a: Rect, b: Rect): Float {
        if (!a.isUseful() || !b.isUseful()) return 0f
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        val intersection = max(0, right - left) * max(0, bottom - top)
        val small = min(a.width() * a.height(), b.width() * b.height()).coerceAtLeast(1)
        return intersection.toFloat() / small.toFloat()
    }

    private fun remapPoint(oldRect: Rect, newRect: Rect, x: Float, y: Float): Pair<Float, Float> {
        if (!oldRect.isUseful() || !newRect.isUseful()) return Pair(x, y)
        val rx = ((x - oldRect.left) / oldRect.width().toFloat()).coerceIn(0.05f, 0.95f)
        val ry = ((y - oldRect.top) / oldRect.height().toFloat()).coerceIn(0.05f, 0.95f)
        return Pair(newRect.left + newRect.width() * rx, newRect.top + newRect.height() * ry)
    }

    private fun normalized(value: String): String = value.lowercase().replace("\\s+".toRegex(), " ").trim()

    private fun NodeSelector.minimumMatchScore(): Int {
        // إذا كان لدينا viewId/text/description نحتاج درجة أعلى. إذا كان العنصر مجرد أيقونة أو Canvas
        // نعتمد على class+bounds بدرجة أقل حتى لا نفقد الأيقونات الفرعية في المشغلات.
        return when {
            viewId.isNotBlank() || text.isNotBlank() || contentDescription.isNotBlank() -> 28
            parentText.isNotBlank() || parentContentDescription.isNotBlank() -> 22
            oldBounds().isUseful() -> 16
            else -> 30
        }
    }

    private fun NodeSelector.signature(): String = listOf(viewId, text, contentDescription, className, parentText, parentContentDescription)
        .joinToString("|") { it.trim() }
        .ifBlank { "$boundsLeft,$boundsTop,$boundsRight,$boundsBottom" }

    private fun NodeSelector.humanLabel(): String = listOf(text, contentDescription, viewId.substringAfterLast('/'), parentText, parentContentDescription)
        .firstOrNull { it.isNotBlank() }.orEmpty()

    private fun NodeSelector.oldBounds(): Rect = Rect(boundsLeft, boundsTop, boundsRight, boundsBottom)

    private fun AccessibilityNodeInfo.safeBounds(): Rect {
        val rect = Rect()
        runCatching { getBoundsInScreen(rect) }
        return rect
    }

    private fun Rect.isUseful(): Boolean = width() > 3 && height() > 3 && right > 0 && bottom > 0

    private fun fullScreenRect(): Rect = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)

    private fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isClickable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun findEditableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isEditable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun findScrollableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        var depth = 0
        while (current != null && depth < 10) {
            if (current.isScrollable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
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

    private fun findFirstScrollable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isScrollable && root.isEnabled) return root
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val result = findFirstScrollable(child)
            if (result != null) return result
        }
        return null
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

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        const val ACTION_START_RECORDING = "com.alomessi.autoflow.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.alomessi.autoflow.STOP_RECORDING"
        const val ACTION_RUN_MACRO = "com.alomessi.autoflow.RUN_MACRO"
        const val ACTION_STOP_RUNNING = "com.alomessi.autoflow.STOP_RUNNING"
        const val EXTRA_MACRO_ID = "macro_id"
        const val EXTRA_MACRO_NAME = "macro_name"
        const val EXTRA_TARGET_PACKAGE = "target_package"

        var instance: AutoFlowAccessibilityService? = null
            private set
    }
}
