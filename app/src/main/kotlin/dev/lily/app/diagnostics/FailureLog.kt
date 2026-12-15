package dev.lily.app.diagnostics

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地失败日志：只记“被吞掉的异常”，不记聊天内容、URL、Key。
 *
 * 目的不是替代崩溃上报，而是让“记忆没写进去 / 日记没生成 / 健康读取失败”这类
 * 静默失败在设备上有据可查；文件上限 128KB，随完整备份一起走。
 */
object FailureLog {
    private const val TAG = "Lily"
    private const val MAX_BYTES = 128 * 1024L
    private var file: File? = null
    private val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun install(context: Context) {
        file = File(context.filesDir, "diagnostics.log")
    }

    @Synchronized
    fun record(area: String, error: Throwable?) {
        Log.w(TAG, "[$area] ${error?.javaClass?.simpleName}: ${error?.message}")
        val target = file ?: return
        runCatching {
            val line = "${time.format(Date())} [$area] ${error?.javaClass?.simpleName}: " +
                (error?.message ?: "unknown").take(300) + "\n"
            if (target.length() > MAX_BYTES) target.writeText("")
            target.appendText(line)
        }
    }
}
