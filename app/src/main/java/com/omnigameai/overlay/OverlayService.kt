package com.omnigameai.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.omnigameai.overlay.START"
        const val ACTION_STOP = "com.omnigameai.overlay.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "omnigame_ai_channel"
        private const val NOTIF_ID = 1042

        @Volatile
        private var instanceRef: WeakReference<OverlayService>? = null

        fun isRunning(): Boolean = instanceRef?.get() != null

        fun onForegroundPackageChanged(ctx: Context, pkg: String) {
            val svc = instanceRef?.get() ?: return
            Handler(Looper.getMainLooper()).post {
                svc.handleForegroundApp(pkg)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var windowManager: WindowManager
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1080
    private var screenH = 2400
    private var screenDpi = 420

    // Overlay views
    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var menuView: View? = null
    private var menuParams: WindowManager.LayoutParams? = null
    private var hudView: View? = null
    private var hudTitle: TextView? = null
    private var hudBody: TextView? = null
    private var menuStatusTv: TextView? = null
    private var playStopBtn: Button? = null
    private var modeBtn: Button? = null
    private var sideBtn: Button? = null
    private var tapToggleBtn: Button? = null

    private var menuExpanded = false
    private var isOverlayVisible = true
    private var currentGamePkg = ""
    private var loopJob: Job? = null
    private var moveHistory = mutableListOf<String>()
    private var cachedBoard: BoardBox? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instanceRef = WeakReference(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        readScreenMetrics()
    }

    private fun readScreenMetrics() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        screenW = dm.widthPixels.coerceAtLeast(360)
        screenH = dm.heightPixels.coerceAtLeast(640)
        screenDpi = dm.densityDpi.coerceAtLeast(160)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // CRITICAL Android 14/15 order: call startForeground(MEDIA_PROJECTION) BEFORE getMediaProjection!
        val notif = buildNotification("Ready — open a watched game for auto-popup")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode != 0 && resultData != null) {
            initMediaProjection(resultCode, resultData)
        }

        if (bubbleView == null) {
            createOverlays()
        }
        updateVisibilityForCurrentApp()
        return START_NOT_STICKY
    }

    private fun initMediaProjection(resultCode: Int, data: Intent) {
        releaseProjection()
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(resultCode, data) ?: return
        mediaProjection = mp

        // CRITICAL Android 14+: Register callback BEFORE createVirtualDisplay!
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    stopAiLoop()
                    setHud("Screen Capture Ended", "Re-open OmniGame AI to restart screen capture.")
                }
            }
        }, mainHandler)

        readScreenMetrics()
        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mp.createVirtualDisplay(
            "OmniGameAI_Capture",
            screenW,
            screenH,
            screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            mainHandler
        )
    }

    private fun captureScreenBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val rawBmp = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            rawBmp.copyPixelsFromBuffer(buffer)
            if (rawBmp.width != image.width) {
                val cropped = Bitmap.createBitmap(rawBmp, 0, 0, image.width, image.height)
                rawBmp.recycle()
                cropped
            } else {
                rawBmp
            }
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun handleForegroundApp(pkg: String) {
        currentGamePkg = pkg
        val watched = Prefs.getWatchedGames(this)
        val inGame = pkg in watched

        // Auto-select Chess Bot Mode on Chess.com, Universal Mode on other games
        if (pkg == "com.chess" && Prefs.getMode(this) != GameMode.CHESS_BOT) {
            Prefs.setMode(this, GameMode.CHESS_BOT)
            cachedBoard = null
            moveHistory.clear()
            refreshMenuButtons()
        } else if (inGame && pkg != "com.chess" && Prefs.getMode(this) != GameMode.UNIVERSAL) {
            Prefs.setMode(this, GameMode.UNIVERSAL)
            refreshMenuButtons()
        }

        if (Prefs.isAutoPopupEnabled(this)) {
            if (inGame) {
                setOverlaysVisible(true)
                setHud("OmniGame AI Ready", "Detected $pkg — tap the floating AI button to start!")
            } else {
                // Auto-stop AI loop when leaving the game so it NEVER taps another app!
                if (loopJob?.isActive == true) stopAiLoop()
                menuExpanded = false
                setOverlaysVisible(false)
            }
        }
    }

    private fun updateVisibilityForCurrentApp() {
        val pkg = GameAccessibilityService.currentForegroundPackage
        if (Prefs.isAutoPopupEnabled(this) && GameAccessibilityService.isConnected() && pkg.isNotBlank()) {
            handleForegroundApp(pkg)
        } else {
            setOverlaysVisible(true)
        }
    }

    private fun setOverlaysVisible(visible: Boolean) {
        isOverlayVisible = visible
        bubbleView?.visibility = if (visible) View.VISIBLE else View.GONE
        menuView?.visibility = if (visible && menuExpanded) View.VISIBLE else View.GONE
        hudView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun createOverlays() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        // 1. Top Non-Touchable Live Commentary HUD
        val hudContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(210, 15, 23, 42))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(180, 56, 189, 248))
            }
        }
        hudTitle = TextView(this).apply {
            text = "OmniGame AI • Ready"
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
        }
        hudBody = TextView(this).apply {
            text = "Tap the floating AI bubble to expand controls."
            textSize = 13f
            setTextColor(Color.WHITE)
            maxLines = 3
        }
        hudContainer.addView(hudTitle)
        hudContainer.addView(hudBody)

        val hudParams = WindowManager.LayoutParams(
            screenW - dp(32),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(36)
        }
        windowManager.addView(hudContainer, hudParams)
        hudView = hudContainer

        // 2. Draggable Floating AI Bubble
        val bubble = TextView(this).apply {
            text = "AI"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38BDF8"))
                setStroke(dp(2), Color.WHITE)
            }
            width = dp(52)
            height = dp(52)
        }
        val bParams = WindowManager.LayoutParams(
            dp(52),
            dp(52),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - dp(68)
            y = screenH / 3
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        bubble.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = bParams.x; startY = bParams.y
                    touchX = ev.rawX; touchY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).toInt()
                    val dy = (ev.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    bParams.x = (startX + dx).coerceIn(0, screenW - dp(52))
                    bParams.y = (startY + dy).coerceIn(0, screenH - dp(52))
                    windowManager.updateViewLayout(bubble, bParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleMenu()
                    true
                }
                else -> false
            }
        }
        windowManager.addView(bubble, bParams)
        bubbleView = bubble
        bubbleParams = bParams

        // 3. Expandable Compact Floating Control Menu
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(238, 15, 23, 42))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
            visibility = View.GONE
        }
        menuStatusTv = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(6))
        }
        menu.addView(menuStatusTv)

        fun makeBtn(label: String, bgHex: String, onClick: () -> Unit): Button =
            Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = dp(10).toFloat()
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(38)
                ).apply { topMargin = dp(6) }
                layoutParams = lp
                setOnClickListener { onClick() }
            }

        playStopBtn = makeBtn("▶ Start Auto AI", "#0284C7") {
            if (loopJob?.isActive == true) stopAiLoop() else startAiLoop()
        }
        val stepBtn = makeBtn("⚡ Run 1 AI Turn", "#7C3AED") {
            runSingleTurn()
        }
        modeBtn = makeBtn("Mode: Chess Bot", "#1E293B") {
            val next = if (Prefs.getMode(this) == GameMode.CHESS_BOT) GameMode.UNIVERSAL else GameMode.CHESS_BOT
            Prefs.setMode(this, next)
            cachedBoard = null
            moveHistory.clear()
            refreshMenuButtons()
        }
        sideBtn = makeBtn("Chess Side: WHITE", "#1E293B") {
            val next = if (Prefs.getChessSide(this) == "white") "black" else "white"
            Prefs.setChessSide(this, next)
            moveHistory.clear()
            refreshMenuButtons()
        }
        tapToggleBtn = makeBtn("Auto-Tap: ON", "#0F766E") {
            Prefs.setAutoTap(this, !Prefs.isAutoTap(this))
            refreshMenuButtons()
        }
        val collapseBtn = makeBtn("Hide Menu", "#334155") { toggleMenu() }
        val quitBtn = makeBtn("✕ Stop Service", "#991B1B") { stopSelf() }

        menu.addView(playStopBtn)
        menu.addView(stepBtn)
        menu.addView(modeBtn)
        menu.addView(sideBtn)
        menu.addView(tapToggleBtn)
        menu.addView(collapseBtn)
        menu.addView(quitBtn)

        val mParams = WindowManager.LayoutParams(
            dp(220),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(14)
            y = dp(116)
        }
        windowManager.addView(menu, mParams)
        menuView = menu
        menuParams = mParams
        refreshMenuButtons()
    }

    private fun toggleMenu() {
        menuExpanded = !menuExpanded
        menuView?.visibility = if (isOverlayVisible && menuExpanded) View.VISIBLE else View.GONE
        refreshMenuButtons()
    }

    private fun refreshMenuButtons() {
        val provider = Prefs.getProvider(this)
        val model = Prefs.getModel(this)
        val mode = Prefs.getMode(this)
        val side = Prefs.getChessSide(this).uppercase()
        val autoTap = Prefs.isAutoTap(this)
        val running = loopJob?.isActive == true

        menuStatusTv?.text = "${provider.displayName}\n$model"
        playStopBtn?.text = if (running) "⏹ Stop Auto AI" else "▶ Start Auto AI"
        modeBtn?.text = "Mode: ${if (mode == GameMode.CHESS_BOT) "Chess Bot" else "Universal"}"
        sideBtn?.visibility = if (mode == GameMode.CHESS_BOT) View.VISIBLE else View.GONE
        sideBtn?.text = "Chess Side: $side"
        tapToggleBtn?.text = if (autoTap) "Auto-Tap: ON (No-ADB)" else "Auto-Tap: OFF (Advise Only)"
    }

    private fun setHud(title: String, body: String) {
        mainHandler.post {
            hudTitle?.text = title
            hudBody?.text = body
        }
    }

    private fun startAiLoop() {
        stopAiLoop()
        loopJob = serviceScope.launch {
            withContext(Dispatchers.Main) { refreshMenuButtons() }
            setHud("OmniGame AI • ACTIVE", "Watching screen with ${Prefs.getProvider(this@OverlayService).displayName}...")
            while (isActive) {
                executeOneTurn()
                delay(Prefs.getIntervalMs(this@OverlayService))
            }
        }
    }

    private fun stopAiLoop() {
        loopJob?.cancel()
        loopJob = null
        mainHandler.post { refreshMenuButtons() }
    }

    private fun runSingleTurn() {
        serviceScope.launch {
            executeOneTurn()
        }
    }

    private suspend fun executeOneTurn() {
        val bmp = captureScreenBitmap()
        if (bmp == null) {
            setHud("Waiting for frame...", "Move or interact with the game screen so MediaProjection updates.")
            return
        }
        try {
            val mode = Prefs.getMode(this)
            val provider = Prefs.getProvider(this)
            val apiKey = Prefs.getApiKey(this)
            val model = Prefs.getModel(this)
            val customUrl = Prefs.getCustomUrl(this)
            val autoTap = Prefs.isAutoTap(this)

            if (mode == GameMode.CHESS_BOT) {
                val side = Prefs.getChessSide(this)
                val box = cachedBoard ?: ChessBoardDetector.detect(bmp).also { cachedBoard = it }
                val fpBefore = ChessBoardDetector.fingerprint(bmp, box)
                val b64 = UniversalAiClient.bitmapToJpegBase64(bmp, maxSide = 960, quality = 80)

                val prompt = buildString {
                    append("You are an entertaining Grandmaster AI playing a SINGLE-PLAYER Chess.com Bot match.\n")
                    append("You play as ${side.uppercase()} (pieces at bottom of board).\n")
                    if (moveHistory.isNotEmpty()) append("Recent moves: ${moveHistory.takeLast(12).joinToString(" ")}\n")
                    append("Inspect every piece carefully! Pick the strongest 100% LEGAL move in UCI (e.g. e2e4, g1f3, e1g1, e7e8q).\n")
                    append("Return ONLY JSON: {\"game_over\":false,\"my_turn\":true,\"move_uci\":\"e2e4\",\"move_san\":\"e4\",\"eval\":\"+0.4\",\"commentary\":\"funny 1-sentence GM commentary\"}")
                }

                setHud("Chess AI • Thinking...", "${provider.displayName} ($model)")
                val dec = UniversalAiClient.askVision(provider, apiKey, model, customUrl, prompt, b64)

                if (dec.gameOver) {
                    setHud("🏁 Game Over (${dec.latencyMs}ms)", dec.commentary)
                    withContext(Dispatchers.Main) { stopAiLoop() }
                    return
                }

                val uci = dec.moveUci
                val validUci = Regex("^[a-h][1-8][a-h][1-8][qrbn]?$").matches(uci)
                var actionTag = "Advise only"
                if (dec.myTurn && validUci && autoTap) {
                    val fromPt = box.squareCenter(uci.substring(0, 2), side)
                    val toPt = box.squareCenter(uci.substring(2, 4), side)
                    if (fromPt != null && toPt != null) {
                        if (!GameAccessibilityService.isConnected()) {
                            actionTag = "Enable Accessibility for Auto-Tap!"
                        } else {
                            GameAccessibilityService.tap(fromPt.first, fromPt.second, 70L)
                            delay(200)
                            GameAccessibilityService.tap(toPt.first, toPt.second, 70L)
                            if (uci.length == 5) {
                                delay(350)
                                GameAccessibilityService.tap(toPt.first, toPt.second, 70L)
                            }
                            actionTag = "Played ${dec.moveSan.ifBlank { uci }}"
                            moveHistory.add(uci)
                            // Wait briefly for bot reply before next turn
                            delay(900)
                            val postBmp = captureScreenBitmap()
                            if (postBmp != null) {
                                val fpPost = ChessBoardDetector.fingerprint(postBmp, box)
                                postBmp.recycle()
                                if (ChessBoardDetector.diff(fpBefore, fpPost) > 3.5f) {
                                    // Wait up to 8s for bot to respond
                                    repeat(12) {
                                        delay(600)
                                        val check = captureScreenBitmap()
                                        if (check != null) {
                                            val d = ChessBoardDetector.diff(fpPost, ChessBoardDetector.fingerprint(check, box))
                                            check.recycle()
                                            if (d > 3.5f) return@repeat
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (validUci) {
                    actionTag = "Best: ${dec.moveSan.ifBlank { uci }} (${uci})"
                }

                setHud(
                    "♟ ${actionTag} • ${dec.evalOrStatus} (${dec.latencyMs}ms)",
                    dec.commentary
                )
            } else {
                // Universal Game Mode (SFS, WorldBox, TABS, Polytopia, Super Auto Pets, etc.)
                val b64 = UniversalAiClient.bitmapToJpegBase64(bmp, maxSide = 960, quality = 76)
                val mission = Prefs.getMissionPrompt(this)
                val prompt = buildString {
                    append("You are an AI player controlling a mobile game live on Android.\n")
                    append("GOAL: $mission\n")
                    append("Look at the screenshot and decide the next best action using normalized coordinates x,y in [0.0..1.0] (0,0 = top-left, 1,1 = bottom-right).\n")
                    append("Actions: \"tap\", \"hold\", \"swipe\", or \"wait\".\n")
                    append("Return ONLY JSON: {\"telemetry\":\"brief game state\",\"action\":\"tap\",\"x\":0.5,\"y\":0.5,\"x2\":0.5,\"y2\":0.5,\"duration_ms\":350,\"commentary\":\"funny 1-sentence commentary\"}")
                }

                setHud("Game AI • Thinking...", "${provider.displayName} ($model)")
                val dec = UniversalAiClient.askVision(provider, apiKey, model, customUrl, prompt, b64)
                val px = dec.xNorm * screenW
                val py = dec.yNorm * screenH
                val px2 = dec.x2Norm * screenW
                val py2 = dec.y2Norm * screenH

                var actNote = dec.action.uppercase()
                if (autoTap && dec.action != "wait") {
                    if (!GameAccessibilityService.isConnected()) {
                        actNote = "Enable Accessibility for Auto-Tap!"
                    } else {
                        when (dec.action) {
                            "tap" -> GameAccessibilityService.tap(px, py, 75L)
                            "hold" -> GameAccessibilityService.tap(px, py, dec.durationMs)
                            "swipe" -> GameAccessibilityService.swipe(px, py, px2, py2, dec.durationMs)
                        }
                        actNote = "${dec.action.uppercase()} (${(dec.xNorm * 100).toInt()}%, ${(dec.yNorm * 100).toInt()}%)"
                    }
                }
                setHud(
                    "🎮 $actNote • ${dec.evalOrStatus} (${dec.latencyMs}ms)",
                    dec.commentary
                )
            }
        } catch (e: Exception) {
            setHud("⚠️ AI Error", e.message ?: e.toString())
        } finally {
            bmp.recycle()
        }
    }

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "OmniGame AI Overlay", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("OmniGame AI Overlay")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun releaseProjection() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        try { mediaProjection?.stop() } catch (_: Exception) {}
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAiLoop()
        serviceScope.cancel()
        releaseProjection()
        listOf(bubbleView, menuView, hudView).forEach { v ->
            if (v != null) try { windowManager.removeView(v) } catch (_: Exception) {}
        }
        instanceRef = null
    }
}
