package com.alomessi.autoflow.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.alomessi.autoflow.data.Macro
import com.alomessi.autoflow.data.MacroRepository
import com.alomessi.autoflow.data.MacroStep

class AutoFlowAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var repository: MacroRepository
    private var overlayRecorder: OverlayRecorder? = null
    private var statusOverlay: FloatingStatusOverlay? = null
    private var currentMacro: Macro? = null
    private val recordedSteps = mutableListOf<MacroStep>()
    private var receiverRegistered = false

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
        toast("تم تفعيل خدمة AutoFlow")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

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

    private fun startRecording(intent: Intent) {
        if (!Settings.canDrawOverlays(this)) {
            toast("يجب تفعيل إذن الظهور فوق التطبيقات أولًا")
            return
        }

        stopRecording(save = false)
        statusOverlay?.remove()

        val id = intent.getLongExtra(EXTRA_MACRO_ID, System.currentTimeMillis())
        val name = intent.getStringExtra(EXTRA_MACRO_NAME).orEmpty().ifBlank { "مهمة جديدة" }
        val targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty().trim()
        currentMacro = Macro(id, name, targetPackage, System.currentTimeMillis(), emptyList())
        recordedSteps.clear()

        if (targetPackage.isNotBlank()) {
            launchTargetPackage(targetPackage)
        }

        // The service is already running in the background. The transparent overlay stays active
        // over other apps so touches can be recorded while the user works normally.
        mainHandler.postDelayed({
            overlayRecorder?.remove()
            overlayRecorder = OverlayRecorder(
                service = this,
                onStepCaptured = ::onStepCaptured,
                onStop = { stopRecording(save = true) }
            ).also {
                it.show()
                it.updateCounter(0)
            }
            toast("بدأ تسجيل المهمة في الخلفية")
        }, 900L)
    }

    private fun stopRecording(save: Boolean) {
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
    }

    private fun onStepCaptured(step: MacroStep, onDone: () -> Unit) {
        recordedSteps.add(step)
        overlayRecorder?.updateCounter(recordedSteps.size)
        overlayRecorder?.setDispatchingState(true)
        dispatchStep(
            step = step,
            onCompleted = {
                overlayRecorder?.setDispatchingState(false)
                onDone()
            },
            onCancelled = {
                overlayRecorder?.setDispatchingState(false)
                onDone()
            }
        )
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
        if (!Settings.canDrawOverlays(this)) {
            toast("فعّل إذن الظهور فوق التطبيقات لعرض مؤشر التنفيذ")
        }

        overlayRecorder?.remove()
        currentMacro = null
        recordedSteps.clear()

        if (macro.targetPackage.isNotBlank()) {
            launchTargetPackage(macro.targetPackage)
        }

        if (Settings.canDrawOverlays(this)) {
            statusOverlay?.show("RUN\n0/${macro.steps.size}")
        }
        toast("بدء تنفيذ: ${macro.name}")
        mainHandler.postDelayed({ runStepsSequentially(macro.steps, index = 0) }, 1200L)
    }

    private fun runStepsSequentially(steps: List<MacroStep>, index: Int) {
        if (index >= steps.size) {
            statusOverlay?.update("OK\n${steps.size}/${steps.size}")
            mainHandler.postDelayed({ statusOverlay?.remove() }, 700L)
            toast("تم تنفيذ المهمة")
            return
        }

        statusOverlay?.update("RUN\n${index + 1}/${steps.size}")
        val step = steps[index]
        mainHandler.postDelayed({
            dispatchStep(
                step = step,
                onCompleted = { runStepsSequentially(steps, index + 1) },
                onCancelled = { runStepsSequentially(steps, index + 1) }
            )
        }, step.delayBeforeMs.coerceAtLeast(80L))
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

        @Volatile
        var instance: AutoFlowAccessibilityService? = null
            private set
    }
}
