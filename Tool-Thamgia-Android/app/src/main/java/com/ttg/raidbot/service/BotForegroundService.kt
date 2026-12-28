package com.ttg.raidbot.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ttg.raidbot.BotConfig
import com.ttg.raidbot.BotState
import com.ttg.raidbot.MainActivity
import com.ttg.raidbot.NormalizedFrame
import com.ttg.raidbot.R
import com.ttg.raidbot.RaidBotEngine
import com.ttg.raidbot.VisionEngine
import org.opencv.android.OpenCVLoader

class BotForegroundService : Service(), BotState.Listener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenW = 1080
    private var screenH = 1920
    private var screenDpi = 420

    private var overlayView: View? = null
    private var windowManager: WindowManager? = null
    private var botEngine: RaidBotEngine? = null

    override fun onCreate() {
        super.onCreate()
        OpenCVLoader.initLocal()
        BotState.speedName = BotConfig.getSpeed(this)
        BotState.autoClaim = BotConfig.isAutoClaim(this)
        BotState.autoScroll = BotConfig.isAutoScroll(this)
        BotState.addListener(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    BotState.log("Không có quyền chụp màn hình (MediaProjection).")
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundCompat()
                setupMediaProjection(resultCode, resultData)
                showOverlay()
                startBotEngine()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, BotForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_badge)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(BotState.status)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dừng", stopIntent)
            .build()
    }

    private fun setupMediaProjection(resultCode: Int, resultData: Intent) {
        releaseProjection()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mgr.getMediaProjection(resultCode, resultData) ?: run {
            BotState.log("Không khởi tạo được MediaProjection.")
            stopSelf()
            return
        }
        // Required on Android 14+ BEFORE createVirtualDisplay
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    BotState.log("Hệ thống đã dừng chụp màn hình.")
                    stopSelf()
                }
            }
        }, mainHandler)

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels.coerceAtLeast(360)
        screenH = metrics.heightPixels.coerceAtLeast(640)
        screenDpi = metrics.densityDpi

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        val vd = mp.createVirtualDisplay(
            "TTGRaidCapture",
            screenW,
            screenH,
            screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler,
        )

        mediaProjection = mp
        imageReader = reader
        virtualDisplay = vd
    }

    private fun captureNormalizedFrame(): NormalizedFrame? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenW
            val fullW = screenW + rowPadding / pixelStride
            val rawBmp = Bitmap.createBitmap(fullW, screenH, Bitmap.Config.ARGB_8888)
            rawBmp.copyPixelsFromBuffer(buffer)
            val cropped = if (rowPadding > 0) {
                Bitmap.createBitmap(rawBmp, 0, 0, screenW, screenH).also { rawBmp.recycle() }
            } else {
                rawBmp
            }
            val norm = VisionEngine.bitmapToNormalizedBgr(cropped)
            cropped.recycle()
            norm
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    private fun startBotEngine() {
        botEngine?.stop()
        val engine = RaidBotEngine(
            context = this,
            captureFrame = ::captureNormalizedFrame,
            tapAction = { x, y ->
                val svc = RaidAccessibilityService.instance
                if (svc == null) {
                    BotState.log("Chưa bật Quyền Trợ năng! Hãy bật trong Cài đặt.")
                    false
                } else {
                    svc.performTap(x, y)
                }
            },
            swipeAction = { x1, y1, x2, y2, dur ->
                RaidAccessibilityService.instance?.performSwipe(x1, y1, x2, y2, dur) ?: false
            },
        )
        engine.loadTemplates()
        botEngine = engine
        BotState.setRunning(true)
        engine.start()
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this) || overlayView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        var initialX = 0; var initialY = 0
        var touchX = 0f; var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x; initialY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    wm.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        view.findViewById<TextView>(R.id.ovToggleBtn).setOnClickListener {
            stopSelf()
        }
        view.findViewById<TextView>(R.id.ovOpenBtn).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
        }

        wm.addView(view, params)
        overlayView = view
        refreshOverlayUi()
    }

    private fun refreshOverlayUi() {
        val v = overlayView ?: return
        v.findViewById<TextView>(R.id.ovStatus).text = BotState.status
        v.findViewById<TextView>(R.id.ovStats).text = "${BotState.joinedCount} TG"
        val toggleBtn = v.findViewById<TextView>(R.id.ovToggleBtn)
        toggleBtn.text = if (BotState.isRunning) "DỪNG" else "BẬT"
        toggleBtn.setBackgroundColor(
            ContextCompat.getColor(this, if (BotState.isRunning) R.color.red else R.color.emerald)
        )
    }

    override fun onStateChanged() {
        mainHandler.post {
            refreshOverlayUi()
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.notify(NOTIF_ID, buildNotification())
        }
    }

    private fun releaseProjection() {
        virtualDisplay?.release(); virtualDisplay = null
        imageReader?.close(); imageReader = null
        mediaProjection?.stop(); mediaProjection = null
    }

    private fun removeOverlay() {
        overlayView?.let { v ->
            try {
                windowManager?.removeView(v)
            } catch (_: Exception) {
            }
        }
        overlayView = null
    }

    override fun onDestroy() {
        BotState.removeListener(this)
        botEngine?.stop()
        botEngine?.releaseTemplates()
        botEngine = null
        BotState.setRunning(false)
        releaseProjection()
        removeOverlay()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.ttg.raidbot.START"
        const val ACTION_STOP = "com.ttg.raidbot.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "ttg_bot_channel"
        private const val NOTIF_ID = 1001
    }
}
