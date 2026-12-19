package com.skydive.agent.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.skydive.agent.MainActivity
import com.skydive.agent.agent.AgentCallbacks
import com.skydive.agent.agent.AgentLoop
import com.skydive.agent.data.SecurePrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service hosting:
 * - a floating draggable control pill (status, voice mic, text prompt, stop)
 * - a touch-transparent full-screen highlight canvas
 * - inline confirmation banner for risky actions
 */
class SkydiveOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SecurePrefs
    private lateinit var agentLoop: AgentLoop

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var pendingConfirm: CompletableDeferred<Boolean>? = null

    private var highlightView: HighlightView? = null
    private var panelView: LinearLayout? = null
    private var statusText: TextView? = null
    private var promptInput: EditText? = null
    private var confirmRow: LinearLayout? = null
    private var confirmLabel: TextView? = null
    private var micButton: Button? = null
    private var runButton: Button? = null
    private var stopButton: Button? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var listening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = SecurePrefs(this)
        agentLoop = AgentLoop(this, prefs)

        ensureChannel()
        startForeground(NOTIF_ID, buildNotification())
        attachHighlightCanvas()
        attachControlPanel()
    }

    override fun onDestroy() {
        isRunning = false
        agentLoop.stop()
        activeJob?.cancel()
        pendingConfirm?.complete(false)
        speechRecognizer?.destroy()
        scope.cancel()
        panelView?.let { runCatching { windowManager.removeView(it) } }
        highlightView?.let { runCatching { windowManager.removeView(it) } }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Skydive Overlay",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Skydive Agent active")
            .setContentText("Floating control pill is on screen")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    private fun attachHighlightCanvas() {
        val view = HighlightView(this)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        highlightView = view
        windowManager.addView(view, params)
    }

    private fun attachControlPanel() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6111827"))
                cornerRadius = dp(18).toFloat()
            }
            elevation = dp(8).toFloat()
        }

        val status = TextView(this).apply {
            text = "Skydive ready"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
        }
        statusText = status
        container.addView(status)

        val input = EditText(this).apply {
            hint = "Tell Skydive what to do…"
            setHintTextColor(Color.parseColor("#9CA3AF"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine(true)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF1F2937"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        promptInput = input
        container.addView(
            input,
            LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val mic = compactButton("Mic", "#2563EB") { toggleVoiceInput() }
        val run = compactButton("Go", "#16A34A") { submitPrompt(input.text.toString()) }
        val stop = compactButton("Stop", "#DC2626") { cancelRun() }
        val close = compactButton("X", "#374151") { stopSelf() }

        micButton = mic
        runButton = run
        stopButton = stop

        listOf(mic, run, stop, close).forEach { btn ->
            actionsRow.addView(
                btn,
                LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    marginEnd = dp(4)
                }
            )
        }
        container.addView(
            actionsRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        val confirmBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF7C2D12"))
                cornerRadius = dp(10).toFloat()
            }
        }
        val confirmMsg = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        confirmLabel = confirmMsg
        confirmBox.addView(confirmMsg)

        val confirmBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        confirmBtns.addView(
            compactButton("Allow", "#16A34A") { pendingConfirm?.complete(true) },
            LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) }
        )
        confirmBtns.addView(
            compactButton("Cancel", "#DC2626") { pendingConfirm?.complete(false) },
            LinearLayout.LayoutParams(0, dp(34), 1f)
        )
        confirmBox.addView(confirmBtns)
        confirmRow = confirmBox
        container.addView(
            confirmBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }

        makeDraggable(status, container, params)
        panelView = container
        windowManager.addView(container, params)
    }

    private fun compactButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeDraggable(
        handle: View,
        panel: View,
        params: WindowManager.LayoutParams
    ) {
        var initialX = 0
        var initialY = 0
        var startRawX = 0f
        var startRawY = 0f

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    startRawX = event.rawX
                    startRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - startRawX).toInt()
                    params.y = initialY + (event.rawY - startRawY).toInt()
                    windowManager.updateViewLayout(panel, params)
                    true
                }
                else -> false
            }
        }
    }

    private fun submitPrompt(raw: String) {
        val goal = raw.trim()
        if (goal.isEmpty()) {
            statusText?.text = "Enter or speak a task first."
            return
        }
        cancelRun()
        activeJob = scope.launch {
            agentLoop.run(
                goal = goal,
                callbacks = object : AgentCallbacks {
                    override fun onStatus(message: String) {
                        statusText?.text = message
                    }

                    override fun onHighlightTap(x: Float, y: Float) {
                        highlightView?.showTap(x, y)
                    }

                    override fun onHighlightSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
                        highlightView?.showSwipe(x1, y1, x2, y2)
                    }

                    override suspend fun onConfirmRisky(reason: String, actionSummary: String): Boolean {
                        val deferred = CompletableDeferred<Boolean>()
                        pendingConfirm = deferred
                        confirmLabel?.text = "Confirm: $actionSummary\n$reason"
                        confirmRow?.visibility = View.VISIBLE
                        return try {
                            deferred.await()
                        } finally {
                            confirmRow?.visibility = View.GONE
                            pendingConfirm = null
                        }
                    }

                    override fun onAskUser(question: String) {
                        statusText?.text = "Question: $question"
                    }

                    override fun onDone(summary: String) {
                        statusText?.text = "Done: $summary"
                    }

                    override fun onError(message: String) {
                        statusText?.text = "Error: $message"
                    }
                }
            )
        }
    }

    private fun cancelRun() {
        agentLoop.stop()
        activeJob?.cancel()
        activeJob = null
        pendingConfirm?.complete(false)
        confirmRow?.visibility = View.GONE
        statusText?.text = "Stopped."
    }

    private fun toggleVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText?.text = "Speech recognition unavailable on this device."
            return
        }
        if (listening) {
            speechRecognizer?.stopListening()
            listening = false
            micButton?.text = "Mic"
            return
        }
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        statusText?.text = "Listening…"
                    }

                    override fun onResults(results: Bundle?) {
                        listening = false
                        micButton?.text = "Mic"
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (spoken.isNotBlank()) {
                            promptInput?.setText(spoken)
                            submitPrompt(spoken)
                        }
                    }

                    override fun onError(error: Int) {
                        listening = false
                        micButton?.text = "Mic"
                        statusText?.text = "Mic error ($error). Try typing instead."
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        listening = true
        micButton?.text = "..."
        speechRecognizer?.startListening(intent)
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    companion object {
        private const val CHANNEL_ID = "skydive_overlay_channel"
        private const val NOTIF_ID = 4107

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
