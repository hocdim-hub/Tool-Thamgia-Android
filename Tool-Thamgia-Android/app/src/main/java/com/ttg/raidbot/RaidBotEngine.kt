package com.ttg.raidbot

import android.content.Context
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class RaidBotEngine(
    private val context: Context,
    private val captureFrame: () -> NormalizedFrame?,
    private val tapAction: (Int, Int) -> Boolean,
    private val swipeAction: (Int, Int, Int, Int, Long) -> Boolean,
) {
    private val templates = HashMap<String, Mat>()
    @Volatile private var stopRequested = false
    private var workerThread: Thread? = null

    private var lastScaleX = 1.0
    private var lastScaleY = 1.0

    val loadedTemplateNames: List<String>
        get() = templates.keys.sorted()

    fun loadTemplates() {
        releaseTemplates()
        val files = listOf(
            "tham_gia" to "tham_gia.png",
            "tham_gia_2" to "tham_gia_2.png",
            "tham_gia_2a" to "tham_gia_2a.png",
            "tham_gia_2b" to "tham_gia_2b.png",
            "nhan" to "nhan.png",
            "xac_nhan" to "xac_nhan.png",
            "nut_x" to "nut_x.png",
            "nut_chat" to "nut_chat.png",
            "chat_marker" to "chat_marker.png",
        )
        for ((key, file) in files) {
            val mat = VisionEngine.loadTemplate(context, file)
            if (mat != null) {
                templates[key] = mat
            }
        }
    }

    fun releaseTemplates() {
        templates.values.forEach { it.release() }
        templates.clear()
    }

    fun start() {
        if (workerThread?.isAlive == true) return
        stopRequested = false
        if (templates.isEmpty()) loadTemplates()
        workerThread = Thread({ runLoop() }, "RaidBotEngineThread").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        stopRequested = true
        workerThread?.interrupt()
    }

    private fun sleepInterruptible(ms: Long): Boolean {
        return try {
            Thread.sleep(max(50L, ms))
            stopRequested
        } catch (_: InterruptedException) {
            true
        }
    }

    private fun grabScreen(): Mat? {
        val frame = captureFrame() ?: return null
        lastScaleX = frame.scaleBackX
        lastScaleY = frame.scaleBackY
        return frame.bgr
    }

    private fun tapCanonical(x: Int, y: Int): Boolean {
        val rx = (x * lastScaleX).roundToInt()
        val ry = (y * lastScaleY).roundToInt()
        return tapAction(rx, ry)
    }

    private fun swipeCanonical(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 320L): Boolean {
        return swipeAction(
            (x1 * lastScaleX).roundToInt(),
            (y1 * lastScaleY).roundToInt(),
            (x2 * lastScaleX).roundToInt(),
            (y2 * lastScaleY).roundToInt(),
            durationMs,
        )
    }

    private fun findChatButton(screen: Mat): MatchResult? {
        val tpl = templates["nut_chat"] ?: return null
        return VisionEngine.matchTemplateMultiScale(
            screen, tpl,
            threshold = 0.72,
            scales = VisionEngine.UI_SCALES,
            requireGreen = false,
            label = "Nút Chat",
        )
    }

    private fun findCloseX(screen: Mat): MatchResult? {
        val tpl = templates["nut_x"] ?: return null
        return VisionEngine.matchTemplateMultiScale(
            screen, tpl,
            threshold = 0.74,
            scales = VisionEngine.UI_SCALES,
            requireGreen = false,
            label = "Nút X",
        )
    }

    private fun findRewardButton(screen: Mat): MatchResult? {
        for ((key, label) in listOf("nhan" to "Nhận", "xac_nhan" to "Xác Nhận")) {
            val tpl = templates[key] ?: continue
            val m = VisionEngine.matchTemplateMultiScale(
                screen, tpl,
                threshold = 0.74,
                scales = VisionEngine.UI_SCALES,
                requireGreen = false,
                label = label,
            )
            if (m != null) return m
        }
        return null
    }

    private fun isInChat(screen: Mat): Boolean {
        val chatTpl = templates["chat_marker"]
        if (chatTpl != null) {
            val sh = screen.rows()
            val sw = screen.cols()
            val roi = Rect(0, (sh * 0.65).toInt(), sw, sh - (sh * 0.65).toInt())
            val m = VisionEngine.matchTemplateMultiScale(
                screen, chatTpl,
                threshold = 0.72,
                scales = VisionEngine.UI_SCALES,
                requireGreen = false,
                searchRoi = roi,
                label = "chat_marker",
            )
            if (m != null) return true
        }
        // Floating map Chat button clearly visible -> outside chat
        val chatBtn = findChatButton(screen)
        if (chatBtn != null && chatBtn.score >= 0.85) return false
        return VisionEngine.hasChatInputBar(screen)
    }

    private fun findJoinButton(screen: Mat, inRoom: Boolean): MatchResult? {
        val sh = screen.rows()
        val sw = screen.cols()
        val roiH = if (inRoom) sh else (sh * 0.84).toInt()
        val roi = Rect(0, 0, sw, roiH)

        if (inRoom) {
            for ((key, label) in listOf(
                "tham_gia_2a" to "Tham gia 2A",
                "tham_gia_2b" to "Tham gia 2B",
                "tham_gia_2" to "Tham gia 2",
            )) {
                val tpl2 = templates[key] ?: continue
                val m2 = VisionEngine.matchTemplateMultiScale(
                    screen, tpl2,
                    threshold = 0.70,
                    scales = VisionEngine.JOIN_ROOM_SCALES,
                    requireGreen = true,
                    minGreenRatio = 0.25,
                    searchRoi = roi,
                    label = label,
                )
                if (m2 != null) return m2
            }
        }

        val tpl = templates["tham_gia"] ?: return null
        return VisionEngine.matchTemplateMultiScale(
            screen, tpl,
            threshold = if (inRoom) 0.68 else 0.74,
            scales = if (inRoom) VisionEngine.JOIN_ROOM_SCALES else VisionEngine.JOIN_CHAT_SCALES,
            requireGreen = true,
            minGreenRatio = if (inRoom) 0.25 else 0.30,
            searchRoi = roi,
            label = "tham_gia",
        )
    }

    private fun isPanelLoaded(screen: Mat): Boolean {
        val sh = screen.rows()
        val sw = screen.cols()
        val x = (sw * 0.17).toInt()
        val y = (sh * 0.23).toInt()
        val w = (sw * 0.66).toInt()
        val h = (sh * 0.50).toInt()
        if (x + w > sw || y + h > sh) return false
        val roi = screen.submat(Rect(x, y, w, h))
        val mean = MatOfDouble()
        val std = MatOfDouble()
        Core.meanStdDev(roi, mean, std)
        val sd = std.get(0, 0)?.getOrNull(0) ?: 0.0
        roi.release(); mean.release(); std.release()
        return sd >= 28.0
    }

    private fun handleRoomAndReturn(firstX: Int, firstY: Int) {
        var roomJoinClicks = 0
        val maxRoomJoinClicks = 2
        var secondRetries = 0
        val maxSecondRetries = 4
        var idleTicks = 0
        var lastX = firstX
        var lastY = firstY

        for (step in 0 until 18) {
            if (stopRequested) return
            val screen = grabScreen() ?: run {
                if (sleepInterruptible(600L)) return
                continue
            }
            try {
                val inChat = isInChat(screen)

                // 1. Always prioritize Tham gia (2A / 2B / 2) FIRST
                if (roomJoinClicks < maxRoomJoinClicks) {
                    val m2 = findJoinButton(screen, inRoom = true)
                    if (m2 != null) {
                        val sameSpot = abs(m2.x - lastX) < 40 && abs(m2.y - lastY) < 40
                        if (!inChat || !sameSpot) {
                            if (tapCanonical(m2.x, m2.y)) {
                                roomJoinClicks++
                                lastX = m2.x; lastY = m2.y
                                BotState.updateStatus(BotState.STATUS_JOINED)
                                BotState.log("Đã bấm Tham gia lần ${roomJoinClicks + 1} (${m2.label}, ${(m2.score * 100).roundToInt()}%).")
                                secondRetries = 0
                                idleTicks = 0
                                if (sleepInterruptible(1800L)) return
                                continue
                            }
                        }
                    }
                }

                // 2. Check reward popup (Xác Nhận / Nhận)
                if (BotState.autoClaim) {
                    val rew = findRewardButton(screen)
                    if (rew != null && !(roomJoinClicks == 0 && rew.label == "Nhận" && secondRetries < maxSecondRetries)) {
                        BotState.updateStatus(BotState.STATUS_CLAIMING)
                        if (tapCanonical(rew.x, rew.y)) {
                            BotState.incReward()
                            BotState.log("Đã bấm ${rew.label} (${(rew.score * 100).roundToInt()}%).")
                            idleTicks = 0
                            if (sleepInterruptible(1400L)) return
                            continue
                        }
                    }
                }

                // 3. Retry 1/4..4/4 with center UP/DOWN scroll before pressing X
                if (roomJoinClicks == 0 && secondRetries < maxSecondRetries) {
                    secondRetries++
                    var scrollNote = ""
                    if (!inChat && BotState.autoScroll && isPanelLoaded(screen)) {
                        if (secondRetries <= 2) {
                            if (swipeCanonical(540, 1320, 540, 620, 300L)) {
                                scrollNote = " (cuộn xuống)"
                            }
                        } else {
                            if (swipeCanonical(540, 620, 540, 1320, 300L)) {
                                scrollNote = " (cuộn lên)"
                            }
                        }
                    }
                    BotState.log("Đang quét lại Tham gia lần 2 ($secondRetries/$maxSecondRetries)$scrollNote...")
                    if (sleepInterruptible(900L)) return
                    continue
                }

                // 4. Back in chat safely
                if (inChat) {
                    BotState.updateStatus(BotState.STATUS_IN_CHAT)
                    return
                }

                // 5. Prioritize Nút Chat before Nút X
                val chatBtn = findChatButton(screen)
                if (chatBtn != null && tapCanonical(chatBtn.x, chatBtn.y)) {
                    BotState.log("Đã bấm Nút Chat để quay lại quét (${(chatBtn.score * 100).roundToInt()}%).")
                    idleTicks = 0
                    if (sleepInterruptible(1500L)) return
                    continue
                }

                val xBtn = findCloseX(screen)
                if (xBtn != null && tapCanonical(xBtn.x, xBtn.y)) {
                    BotState.log("Đã bấm Nút X đóng bảng (${(xBtn.score * 100).roundToInt()}%).")
                    idleTicks = 0
                    if (sleepInterruptible(1400L)) return
                    val afterX = grabScreen()
                    if (afterX != null) {
                        try {
                            if (!isInChat(afterX)) {
                                val cbAfter = findChatButton(afterX)
                                if (cbAfter != null && tapCanonical(cbAfter.x, cbAfter.y)) {
                                    BotState.log("Đã bấm Nút Chat sau Nút X (${(cbAfter.score * 100).roundToInt()}%).")
                                    if (sleepInterruptible(1500L)) return
                                }
                            }
                        } finally {
                            afterX.release()
                        }
                    }
                    continue
                }

                idleTicks++
                if (idleTicks >= 4) {
                    BotState.log("Không thấy Nút X/Chat, quay lại vòng quét chính.")
                    return
                }
                if (sleepInterruptible(1000L)) return
            } finally {
                screen.release()
            }
        }
    }

    private fun scrollChatSweep(): MatchResult? {
        if (!BotState.autoScroll) return null
        val cx = 626
        val yTop = 640
        val yBot = 1320
        val maxUp = 2
        var wentUp = 0

        for (step in 1..maxUp) {
            if (stopRequested) return null
            if (!swipeCanonical(cx, yTop, cx, yBot, 340L)) break
            wentUp++
            if (sleepInterruptible(650L)) return null
            val sc = grabScreen() ?: break
            try {
                if (!isInChat(sc)) break
                val m = findJoinButton(sc, inRoom = false)
                if (m != null) {
                    BotState.log("Cuộn lên ($step/$maxUp) thấy nút Tham gia chưa bấm!")
                    return m
                }
            } finally {
                sc.release()
            }
        }

        for (step in 0..(wentUp)) {
            if (stopRequested) return null
            if (!swipeCanonical(cx, yBot, cx, yTop, 280L)) break
            if (sleepInterruptible(550L)) return null
            val sc = grabScreen() ?: break
            try {
                if (!isInChat(sc)) break
                val m = findJoinButton(sc, inRoom = false)
                if (m != null) {
                    BotState.log("Cuộn xuống thấy nút Tham gia chưa bấm!")
                    return m
                }
            } finally {
                sc.release()
            }
        }
        return null
    }

    private fun runLoop() {
        BotState.log("Bắt đầu chạy (mẫu đã nạp: ${templates.size}).")
        var lastWaitingLog = 0L
        var lastOutsideLog = 0L
        var idleSinceScroll = 0

        while (!stopRequested) {
            val screen = grabScreen()
            if (screen == null) {
                BotState.updateStatus(BotState.STATUS_WAITING)
                if (sleepInterruptible(800L)) break
                continue
            }

            var handledAndReleased = false
            try {
                if (!templates.containsKey("tham_gia")) {
                    BotState.log("Thiếu file mẫu templates/tham_gia.png trong APK!")
                    BotState.updateStatus(BotState.STATUS_WAITING)
                    if (sleepInterruptible(4000L)) break
                    continue
                }

                val inChat = isInChat(screen)
                if (inChat) {
                    BotState.updateStatus(BotState.STATUS_SEARCHING)
                    val m = findJoinButton(screen, inRoom = false)
                    screen.release()
                    handledAndReleased = true

                    if (m != null) {
                        idleSinceScroll = 0
                        if (tapCanonical(m.x, m.y)) {
                            BotState.incJoined()
                            BotState.updateStatus(BotState.STATUS_JOINED)
                            BotState.log("Bấm Tham gia trong chat (${(m.score * 100).roundToInt()}%, xanh ${(m.greenRatio * 100).roundToInt()}%).")
                            lastWaitingLog = 0L
                            if (sleepInterruptible(1800L)) break
                            handleRoomAndReturn(m.x, m.y)
                            continue
                        }
                    } else {
                        if (BotState.autoScroll && idleSinceScroll >= 1) {
                            idleSinceScroll = 0
                            BotState.log("Đang cuộn lên/xuống giữa thanh chat kiểm tra lời mời còn sót...")
                            val found = scrollChatSweep()
                            if (found != null && tapCanonical(found.x, found.y)) {
                                BotState.incJoined()
                                BotState.updateStatus(BotState.STATUS_JOINED)
                                BotState.log("Đã bấm Tham gia sau khi cuộn (${(found.score * 100).roundToInt()}%).")
                                lastWaitingLog = 0L
                                if (sleepInterruptible(1800L)) break
                                handleRoomAndReturn(found.x, found.y)
                                continue
                            }
                        } else {
                            idleSinceScroll++
                        }

                        val interval = BotConfig.SPEED_INTERVALS_MS[BotState.speedName] ?: 3000L
                        BotState.updateStatus(BotState.STATUS_WAITING)
                        val now = System.currentTimeMillis()
                        if (now - lastWaitingLog >= max(6000L, interval * 2)) {
                            BotState.log("Chưa có ai mời Tổng Tấn Công, đợi ${interval / 1000.0}s quét lại...")
                            lastWaitingLog = now
                        }
                        if (sleepInterruptible(interval)) break
                    }
                } else {
                    val joinRoom = findJoinButton(screen, inRoom = true)
                    if (joinRoom != null) {
                        screen.release()
                        handledAndReleased = true
                        if (tapCanonical(joinRoom.x, joinRoom.y)) {
                            BotState.incJoined()
                            BotState.updateStatus(BotState.STATUS_JOINED)
                            BotState.log("Đã bấm Tham gia trong bảng phòng (${joinRoom.label}, ${(joinRoom.score * 100).roundToInt()}%).")
                            if (sleepInterruptible(1600L)) break
                            handleRoomAndReturn(joinRoom.x, joinRoom.y)
                            continue
                        }
                    } else {
                        val reward = if (BotState.autoClaim) findRewardButton(screen) else null
                        if (reward != null) {
                            screen.release()
                            handledAndReleased = true
                            BotState.updateStatus(BotState.STATUS_CLAIMING)
                            if (tapCanonical(reward.x, reward.y)) {
                                BotState.incReward()
                                BotState.log("Đang nhận thưởng — đã bấm ${reward.label} (${(reward.score * 100).roundToInt()}%).")
                                if (sleepInterruptible(1400L)) break
                                continue
                            }
                        } else {
                            val chatBtn = findChatButton(screen)
                            screen.release()
                            handledAndReleased = true
                            if (chatBtn != null) {
                                if (tapCanonical(chatBtn.x, chatBtn.y)) {
                                    BotState.log("Đang ngoài chat — đã bấm Nút Chat (${(chatBtn.score * 100).roundToInt()}%).")
                                    if (sleepInterruptible(1500L)) break
                                    continue
                                }
                            } else {
                                val now = System.currentTimeMillis()
                                if (now - lastOutsideLog >= 8000L) {
                                    BotState.log("Đang ngoài thanh chat — hãy mở mục Chat trong game.")
                                    lastOutsideLog = now
                                }
                                BotState.updateStatus(BotState.STATUS_WAITING)
                                if (sleepInterruptible(2500L)) break
                            }
                        }
                    }
                }
            } finally {
                if (!handledAndReleased) screen.release()
            }
        }

        BotState.log("Đã dừng tool.")
    }
}
