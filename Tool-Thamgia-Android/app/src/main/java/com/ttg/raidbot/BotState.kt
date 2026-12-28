package com.ttg.raidbot

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object BotState {
    const val STATUS_IN_CHAT = "Đang ở trong chat"
    const val STATUS_SEARCHING = "Đang tìm nút Tham gia"
    const val STATUS_JOINED = "Đã bấm Tham gia"
    const val STATUS_CLAIMING = "Đang nhận thưởng"
    const val STATUS_WAITING = "Đang chờ người mời"

    interface Listener {
        fun onStateChanged()
    }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val logsBuffer = ArrayDeque<String>()

    @Volatile var isRunning: Boolean = false
    @Volatile var status: String = STATUS_WAITING
    @Volatile var joinedCount: Int = 0
    @Volatile var rewardCount: Int = 0
    @Volatile var speedName: String = "Vừa"
    @Volatile var autoClaim: Boolean = true
    @Volatile var autoScroll: Boolean = true

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyAllListeners() {
        for (l in listeners) {
            l.onStateChanged()
        }
    }

    fun setRunning(running: Boolean) {
        isRunning = running
        if (!running) {
            status = STATUS_WAITING
        }
        notifyAllListeners()
    }

    fun updateStatus(newStatus: String) {
        if (status != newStatus) {
            status = newStatus
            notifyAllListeners()
        }
    }

    fun incJoined() {
        joinedCount += 1
        notifyAllListeners()
    }

    fun incReward() {
        rewardCount += 1
        notifyAllListeners()
    }

    @Synchronized
    fun log(message: String) {
        val line = "[${timeFmt.format(Date())}] $message"
        logsBuffer.addLast(line)
        while (logsBuffer.size > 160) {
            logsBuffer.removeFirst()
        }
        notifyAllListeners()
    }

    @Synchronized
    fun getLogsText(): String = logsBuffer.joinToString("\n")

    @Synchronized
    fun clearLogs() {
        logsBuffer.clear()
        notifyAllListeners()
    }
}
