package com.example.catgatekeeper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.VideoView

class WatchService : Service() {

    companion object {
        @Volatile var running = false
        private const val CHANNEL = "cg_watch"
        private val WATCHED = setOf(
            "com.google.android.youtube",
            "app.revanced.android.youtube"
        )
        private const val RESET_AFTER_AWAY_SEC = 10 * 60
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var usm: UsageStatsManager
    private lateinit var wm: WindowManager

    private var currentPkg: String? = null
    private var lastQuery = 0L
    private var watchedSec = 0
    private var awaySec = 0
    private var limitSec = 20 * 60
    private var breakSec = 60

    private var overlay: FrameLayout? = null
    private var countdown: TextView? = null
    private var breakLeft = 0

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (_: Exception) {}
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("cg", MODE_PRIVATE)
        limitSec = prefs.getInt("limitMin", 20) * 60
        breakSec = prefs.getInt("breakSec", 60)

        usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Cat Gatekeeper", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Cat Gatekeeper работает")
            .setContentText("Слежу за временем в YouTube")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            // FOREGROUND_SERVICE_TYPE_SPECIAL_USE = 1 shl 30
            startForeground(1, notification, 1 shl 30)
        } else {
            startForeground(1, notification)
        }

        lastQuery = System.currentTimeMillis() - 10 * 60 * 1000
        watchedSec = 0
        awaySec = 0
        running = true
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(tick)
        hideOverlay()
        super.onDestroy()
    }

    private fun updateForeground() {
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(lastQuery, now)
        lastQuery = now
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> currentPkg = e.packageName
                UsageEvents.Event.MOVE_TO_BACKGROUND ->
                    if (e.packageName == currentPkg) currentPkg = null
            }
        }
    }

    private fun step() {
        updateForeground()

        if (overlay != null) {
            breakLeft--
            countdown?.text = "Перерыв: " + fmt(breakLeft)
            if (breakLeft <= 0) hideOverlay()
            return
        }

        if (currentPkg in WATCHED) {
            awaySec = 0
            watchedSec++
            if (watchedSec >= limitSec) {
                watchedSec = 0
                showOverlay()
            }
        } else {
            awaySec++
            if (awaySec >= RESET_AFTER_AWAY_SEC) watchedSec = 0
        }
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        breakLeft = breakSec

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true // перехватывает касания
            keepScreenOn = true
        }

        val resId = resources.getIdentifier("cat", "raw", packageName)
        if (resId != 0) {
            val video = VideoView(this)
            video.setVideoURI(Uri.parse("android.resource://$packageName/$resId"))
            video.setOnPreparedListener { it.isLooping = true; video.start() }
            root.addView(
                video,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
        } else {
            root.addView(
                TextView(this).apply {
                    text = "🐱"; textSize = 96f; gravity = Gravity.CENTER
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
        }

        countdown = TextView(this).apply {
            text = "Перерыв: " + fmt(breakLeft)
            setTextColor(Color.WHITE)
            textSize = 28f
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            gravity = Gravity.CENTER
        }
        root.addView(
            countdown,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply { bottomMargin = 160 }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        try {
            wm.addView(root, params)
            overlay = root
        } catch (_: Exception) {
            return
        }

        // Уводим YouTube с переднего плана (ставит видео на паузу)
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun hideOverlay() {
        overlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlay = null
        countdown = null
    }

    private fun fmt(s: Int) = "%d:%02d".format(s.coerceAtLeast(0) / 60, s.coerceAtLeast(0) % 60)
}
