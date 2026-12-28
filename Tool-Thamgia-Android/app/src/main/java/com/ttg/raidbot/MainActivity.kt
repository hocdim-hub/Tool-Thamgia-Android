package com.ttg.raidbot

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ttg.raidbot.service.BotForegroundService
import com.ttg.raidbot.service.RaidAccessibilityService
import org.opencv.android.OpenCVLoader

class MainActivity : AppCompatActivity(), BotState.Listener {

    private lateinit var tvPermAccessibility: TextView
    private lateinit var btnPermAccessibility: Button
    private lateinit var tvPermOverlay: TextView
    private lateinit var btnPermOverlay: Button
    private lateinit var btnStartStop: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvJoinedCount: TextView
    private lateinit var tvRewardCount: TextView
    private lateinit var btnSpeedFast: Button
    private lateinit var btnSpeedMedium: Button
    private lateinit var btnSpeedSlow: Button
    private lateinit var btnToggleScroll: Button
    private lateinit var btnToggleClaim: Button
    private lateinit var tvTemplatesSummary: TextView
    private lateinit var tvLog: TextView
    private lateinit var logScroll: ScrollView

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(this, BotForegroundService::class.java).apply {
                action = BotForegroundService.ACTION_START
                putExtra(BotForegroundService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(BotForegroundService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, svcIntent)
        } else {
            BotState.log("Bạn chưa cấp quyền chụp màn hình.")
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        OpenCVLoader.initLocal()

        BotState.speedName = BotConfig.getSpeed(this)
        BotState.autoClaim = BotConfig.isAutoClaim(this)
        BotState.autoScroll = BotConfig.isAutoScroll(this)

        bindViews()
        setupClicks()
        checkBundledTemplates()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (BotState.getLogsText().isEmpty()) {
            BotState.log("Sẵn sàng! Hãy bật Quyền Trợ năng + Hiển thị đè, rồi bấm BẮT ĐẦU.")
        }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        BotState.addListener(this)
        refreshUi()
    }

    override fun onPause() {
        BotState.removeListener(this)
        super.onPause()
    }

    private fun bindViews() {
        tvPermAccessibility = findViewById(R.id.tvPermAccessibility)
        btnPermAccessibility = findViewById(R.id.btnPermAccessibility)
        tvPermOverlay = findViewById(R.id.tvPermOverlay)
        btnPermOverlay = findViewById(R.id.btnPermOverlay)
        btnStartStop = findViewById(R.id.btnStartStop)
        tvStatus = findViewById(R.id.tvStatus)
        tvJoinedCount = findViewById(R.id.tvJoinedCount)
        tvRewardCount = findViewById(R.id.tvRewardCount)
        btnSpeedFast = findViewById(R.id.btnSpeedFast)
        btnSpeedMedium = findViewById(R.id.btnSpeedMedium)
        btnSpeedSlow = findViewById(R.id.btnSpeedSlow)
        btnToggleScroll = findViewById(R.id.btnToggleScroll)
        btnToggleClaim = findViewById(R.id.btnToggleClaim)
        tvTemplatesSummary = findViewById(R.id.tvTemplatesSummary)
        tvLog = findViewById(R.id.tvLog)
        logScroll = findViewById(R.id.logScroll)
    }

    private fun setupClicks() {
        btnPermAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnPermOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            startActivity(intent)
        }
        btnStartStop.setOnClickListener {
            if (BotState.isRunning) {
                startService(Intent(this, BotForegroundService::class.java).apply {
                    action = BotForegroundService.ACTION_STOP
                })
            } else {
                if (!RaidAccessibilityService.isEnabled) {
                    Toast.makeText(this, "Hãy bật Quyền Trợ năng trước!", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    return@setOnClickListener
                }
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Hãy bật quyền Hiển thị đè lên ứng dụng khác!", Toast.LENGTH_LONG).show()
                    btnPermOverlay.performClick()
                    return@setOnClickListener
                }
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                captureLauncher.launch(mgr.createScreenCaptureIntent())
            }
        }
        btnSpeedFast.setOnClickListener { setSpeed("Nhanh") }
        btnSpeedMedium.setOnClickListener { setSpeed("Vừa") }
        btnSpeedSlow.setOnClickListener { setSpeed("Chậm") }
        btnToggleScroll.setOnClickListener {
            BotConfig.setAutoScroll(this, !BotState.autoScroll)
            BotState.log("Đã ${if (BotState.autoScroll) "BẬT" else "TẮT"} tự cuộn tìm lời mời.")
            refreshUi()
        }
        btnToggleClaim.setOnClickListener {
            BotConfig.setAutoClaim(this, !BotState.autoClaim)
            BotState.log("Đã ${if (BotState.autoClaim) "BẬT" else "TẮT"} tự nhận thưởng.")
            refreshUi()
        }
        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            BotState.clearLogs()
        }
    }

    private fun setSpeed(speed: String) {
        BotConfig.setSpeed(this, speed)
        BotState.log("Đã đổi tốc độ quét sang '$speed'.")
        refreshUi()
    }

    private fun checkBundledTemplates() {
        val count = try {
            assets.list("templates")?.count { it.endsWith(".png") } ?: 0
        } catch (_: Exception) {
            0
        }
        if (count > 0) {
            tvTemplatesSummary.text = "✓ Đã nạp sẵn $count mẫu ảnh nhận diện trong APK."
            tvTemplatesSummary.setTextColor(ContextCompat.getColor(this, R.color.emerald))
        } else {
            tvTemplatesSummary.text = "⚠ Chưa có mẫu ảnh trong app/src/main/assets/templates/!"
            tvTemplatesSummary.setTextColor(ContextCompat.getColor(this, R.color.amber))
        }
    }

    private fun refreshUi() {
        val accOk = RaidAccessibilityService.isEnabled
        tvPermAccessibility.text = if (accOk) "● Quyền Trợ năng: ĐÃ BẬT" else "● Quyền Trợ năng: CHƯA BẬT"
        tvPermAccessibility.setTextColor(ContextCompat.getColor(this, if (accOk) R.color.emerald else R.color.red))
        btnPermAccessibility.text = if (accOk) "OK" else "Bật"

        val ovOk = Settings.canDrawOverlays(this)
        tvPermOverlay.text = if (ovOk) "● Hiển thị đè lên game: ĐÃ BẬT" else "● Hiển thị đè lên game: CHƯA BẬT"
        tvPermOverlay.setTextColor(ContextCompat.getColor(this, if (ovOk) R.color.emerald else R.color.red))
        btnPermOverlay.text = if (ovOk) "OK" else "Bật"

        if (BotState.isRunning) {
            btnStartStop.text = "■   DỪNG"
            btnStartStop.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.red))
            btnStartStop.setTextColor(0xFFFFFFFF.toInt())
        } else {
            btnStartStop.text = "▶   BẮT ĐẦU"
            btnStartStop.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.emerald))
            btnStartStop.setTextColor(ContextCompat.getColor(this, R.color.emerald_text_dark))
        }

        tvStatus.text = BotState.status
        tvJoinedCount.text = "Đã tham gia: ${BotState.joinedCount}"
        tvRewardCount.text = "Đã nhận thưởng: ${BotState.rewardCount}"

        val emerald = ContextCompat.getColor(this, R.color.emerald)
        val darkBtn = ContextCompat.getColor(this, R.color.card_inner)
        val darkText = ContextCompat.getColor(this, R.color.emerald_text_dark)
        val mutedText = ContextCompat.getColor(this, R.color.text_muted)

        listOf("Nhanh" to btnSpeedFast, "Vừa" to btnSpeedMedium, "Chậm" to btnSpeedSlow).forEach { (name, btn) ->
            val selected = BotState.speedName == name
            btn.backgroundTintList = ColorStateList.valueOf(if (selected) emerald else darkBtn)
            btn.setTextColor(if (selected) darkText else mutedText)
        }

        btnToggleScroll.text = if (BotState.autoScroll) "Cuộn tìm: BẬT" else "Cuộn tìm: TẮT"
        btnToggleScroll.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (BotState.autoScroll) R.color.sky_bg else R.color.card_inner)
        )
        btnToggleScroll.setTextColor(
            ContextCompat.getColor(this, if (BotState.autoScroll) R.color.sky else R.color.text_muted)
        )

        btnToggleClaim.text = if (BotState.autoClaim) "Nhận thưởng: BẬT" else "Nhận thưởng: TẮT"
        btnToggleClaim.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (BotState.autoClaim) R.color.emerald_bg else R.color.card_inner)
        )
        btnToggleClaim.setTextColor(
            ContextCompat.getColor(this, if (BotState.autoClaim) R.color.emerald else R.color.text_muted)
        )

        tvLog.text = BotState.getLogsText()
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    override fun onStateChanged() {
        runOnUiThread { refreshUi() }
    }
}
