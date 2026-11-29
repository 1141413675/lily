package dev.lily.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.lily.app.LilyApp
import kotlinx.coroutines.launch

/**
 * Debug-build bridge for the `xiaoman` CLI:
 * `adb shell am broadcast -n dev.lily.app/.debug.DebugReceiver -a dev.lily.debug.RUN --es goal "打开设置" --es run_id r1`.
 *
 * RUN hands the task to the agent session (the foreground [dev.lily.app.AgentService] is
 * started for it); approvals and questions still go to the user through the app. Every RUN ends
 * with a `Failed` or `PhoneTaskFinished` logcat line for its run id.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as LilyApp).graph
        val command = DebugCommand.parse(intent.action, intent::getStringExtra, graph.runIds::generate)
        when (command) {
            null -> Log.w(TAG, "debug: unknown action ${intent.action}")
            is DebugCommand.Run -> {
                Log.i(TAG, "debug: run ${command.runId} skill=${command.skill ?: "-"}")
                graph.session.runPhoneTask(command.goal, command.skill, command.runId)
            }
            is DebugCommand.InvalidRun -> {
                Log.w(TAG, "debug: run rejected: ${command.message}")
                graph.session.fail(command.runId, command.message)
            }
            DebugCommand.Stop -> {
                Log.i(TAG, "debug: stop")
                graph.session.stop()
            }
            is DebugCommand.Say -> {
                Log.i(TAG, "debug: say")
                android.os.Handler(android.os.Looper.getMainLooper()).post { Log.i(TAG, "debug: say -> ${graph.session.submit(command.text)}") }
            }
            DebugCommand.CallNotification -> {
                // 走真实的通话服务发通知：系统的 CallStyle 检查要求通知来自前台服务，
                // 直接 notify 会被判为「不是通话通知」而拒收。
                val startedAt = System.currentTimeMillis()
                try {
                    androidx.core.content.ContextCompat.startForegroundService(
                        context,
                        android.content.Intent(context, dev.lily.app.voice.CallService::class.java)
                            .putExtra(dev.lily.app.voice.CallService.EXTRA_STARTED_AT, startedAt),
                    )
                    Log.i(TAG, "debug: call notification requested at $startedAt")
                } catch (e: Exception) {
                    Log.w(TAG, "debug: call notification failed: ${e.message}")
                }
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                val allowed = runCatching {
                    manager.javaClass.getMethod("canPostPromotedNotifications").invoke(manager) as? Boolean
                }.getOrNull()
                Log.i(TAG, "debug: canPostPromotedNotifications=$allowed")
            }
            DebugCommand.AsrTest -> {
                // 真机日志常常读不到，把服务端原始原因写文件，adb 直接取。
                val appContext = context.applicationContext
                val settings = graph.settings.current
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    val asr = settings.asr
                    out.append("vendor=${asr.vendor}\n")
                    out.append("baseUrl=${asr.active.baseUrl}\n")
                    out.append("resourceId=${asr.resourceId}\n")
                    out.append("apiKeyLen=${asr.active.apiKey.length}\n")
                    out.append("apiKeyArk=${asr.active.apiKey.startsWith("ark-", true)}\n")
                    // DNS 与两条 WebSocket 端点的对比：卡在哪一步一目了然。
                    runCatching {
                        val t0 = System.currentTimeMillis()
                        val addrs = java.net.InetAddress.getAllByName("openspeech.bytedance.com")
                        out.append("dnsMs=${System.currentTimeMillis() - t0}\n")
                        addrs.forEach { out.append("dns=${it.hostAddress} (${it.javaClass.simpleName})\n") }
                    }.onFailure { out.append("dns-ERROR: ${it.message}\n") }

                    val sample = appContext.filesDir.resolve("calls").listFiles()
                        ?.filter { it.isDirectory }?.maxByOrNull { it.name }
                        ?.listFiles()?.filter { it.isFile && it.name.startsWith("u-") && it.name.endsWith(".wav") }
                        ?.maxByOrNull { it.name }
                    out.append("sample=${sample?.name}\n")
                    if (sample == null) {
                        out.append("RESULT: 没有可用的录音\n")
                    } else {
                        try {
                            val text = dev.lily.app.voice.VoiceApi().transcribe(asr, sample)
                            out.append("RESULT: $text\n")
                        } catch (e: Exception) {
                            out.append("RESULT-ERROR: ${e.javaClass.simpleName}: ${e.message}\n")
                            e.stackTrace.take(8).forEach { out.append("  at $it\n") }
                        }
                    }
                    runCatching {
                        appContext.filesDir.resolve("asr-test.txt").writeText(out.toString())
                    }
                    Log.i(TAG, "debug: asr test done")
                }
            }
            DebugCommand.Health -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    val health = graph.health
                    runCatching {
                        val snapshot = health.read()
                        out.append("source=${snapshot.source}\n")
                        out.append("steps=${snapshot.steps}\n")
                        out.append("sleep=${snapshot.sleepMinutes}\n")
                        out.append("restingHr=${snapshot.restingHeartRate}\n")
                        snapshot.metrics.forEach { m ->
                            out.append("metric: ${dev.lily.health.HealthNarrator.describe(m)}\n")
                        }
                        out.append("--- context ---\n")
                        out.append(health.contextText())
                    }.onFailure {
                        out.append("ERROR: ${it.message}\n")
                    }
                    runCatching {
                        appContext.filesDir.resolve("health-test.txt").writeText(out.toString())
                    }
                }
            }
            DebugCommand.Style -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    runCatching {
                        val store = graph.styleSamplesFor(dev.lily.app.persona.AgentDirectory.PRIMARY_ID)
                        store.collect("在吗", "在的，你说。")
                        store.collect("今天好累", "那先歇会儿，别硬撑。")
                        store.collect("吃了吗", "还没，正想着问你呢。")
                        store.collect("讲个笑话", "我不太会讲笑话，但我可以听你说。")
                        out.append("candidates=${store.candidates.value.size}\n")
                        out.append("--- selected ---\n")
                        store.selected().forEach { out.append("Q: ${it.user}\nA: ${it.reply}\n") }
                    }.onFailure { out.append("ERROR: ${it.message}\n") }
                    runCatching {
                        appContext.filesDir.resolve("style-test.txt").writeText(out.toString())
                    }
                }
            }
            DebugCommand.Mcp -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    runCatching {
                        // 真机上的正则引擎是 ICU，比 JVM 严：占位符的收尾 `}` 没转义就报语法错。
                        // 这里跑的就是当初崩掉的那条路径——真的去解析一份带占位符的配置。
                        val parsed = dev.lily.mcp.McpConfig.parse(
                            """{"mcpServers":{"http":{"url":"https://example.test?key=${'$'}{TOKEN}"}}}""",
                            mapOf("TOKEN" to "secret"),
                        )
                        out.append("parsed servers=${parsed.servers.size}\n")
                        out.append("url=${parsed.servers.firstOrNull()?.url}\n")
                        out.append("warnings=${parsed.warnings}\n")
                        val config = graph.mcpConfig(dev.lily.mcp.McpSelection())
                        out.append("mcp servers=${config.servers.size} warnings=${config.warnings}\n")
                    }.onFailure { out.append("ERROR: ${it.message}\n") }
                    runCatching {
                        appContext.filesDir.resolve("mcp-test.txt").writeText(out.toString())
                    }
                }
            }
            is DebugCommand.Song -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    runCatching {
                        out.append("query=${command.query}\n")
                        val found = graph.songs.find(command.query)
                        out.append("candidates=${found.size}\n")
                        found.take(5).forEach {
                            out.append("  - ${it.title} / ${it.artist} / preview=${it.previewUrl.isNotEmpty()}\n")
                        }
                        val result = graph.songs.playSong(command.query)
                        out.append("result=${result.say()}\n")
                        out.append("isPlaying=${graph.media.isPlaying()}\n")
                        out.append("title=${graph.media.currentTitle()}\n")
                    }.onFailure { out.append("ERROR: ${it.message}\n") }
                    runCatching {
                        appContext.filesDir.resolve("song-test.txt").writeText(out.toString())
                    }
                }
            }
            DebugCommand.Media -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    runCatching {
                        val media = graph.media
                        out.append("isPlaying=${media.isPlaying()}\n")
                        out.append("title=${media.currentTitle()}\n")
                        out.append("artist=${media.currentArtist()}\n")
                        out.append("pause-ok=${media.command(dev.lily.app.device.MediaAction.PAUSE)}\n")
                    }.onFailure { out.append("ERROR: ${it.message}\n") }
                    runCatching {
                        appContext.filesDir.resolve("media-test.txt").writeText(out.toString())
                    }
                }
            }
            DebugCommand.Calendar -> {
                val appContext = context.applicationContext
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    runCatching {
                        val schedule = graph.calendar.read(java.time.LocalDate.now())
                        out.append("events=${schedule.events.size}\n")
                        schedule.events.forEach { out.append("- ${it.describe()}\n") }
                        out.append("--- section ---\n")
                        out.append(dev.lily.app.device.DeviceNarrator.scheduleSection(schedule))
                    }.onFailure { out.append("ERROR: ${it.message}\n") }
                    runCatching {
                        appContext.filesDir.resolve("calendar-test.txt").writeText(out.toString())
                    }
                }
            }
            DebugCommand.Capability -> {
                val appContext = context.applicationContext
                val settings = graph.settings.current
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val out = StringBuilder()
                    val key = settings.unified.voiceApiKey.ifBlank { settings.unified.apiKey }
                    val ark = settings.unified.apiKey
                    out.append("voiceKeyLen=${key.length} arkKeyLen=${ark.length}\n")
                    runCatching {
                        dev.lily.app.voice.VolcCapability(appContext).probe(key, ark).forEach { r ->
                            out.append("${if (r.ok) "OK " else "FAIL "} ${r.title}: ${r.detail}\n")
                        }
                    }.onFailure {
                        out.append("ERROR: ${it.message}\n")
                    }
                    runCatching {
                        appContext.filesDir.resolve("capability.txt").writeText(out.toString())
                    }
                }
            }
            is DebugCommand.CompanionTool -> {
                // 直接触发她的一项能力，用来验证「她能主动发图 / 发动态」这条链路。
                val pending = goAsync()
                graph.scope.launch {
                    try {
                        val result = when (command.tool) {
                            dev.lily.agent.AgentTools.SEND_IMAGE ->
                                graph.chatImages.generateAndPost(command.text, null)
                            dev.lily.agent.AgentTools.POST_DYNAMIC -> {
                                val post = graph.feedStore.addHer(
                                    command.text.ifBlank { "今天有点想说话。" },
                                    System.currentTimeMillis(),
                                    dev.lily.app.feed.FeedStore.SOURCE_MODEL,
                                )
                                if (post == null) "这条动态没能发出去。" else "动态已经发出去了。"
                            }
                            else -> "未知能力 ${command.tool}"
                        }
                        Log.i(TAG, "debug: companion tool ${command.tool} -> $result")
                    } catch (e: Exception) {
                        Log.w(TAG, "debug: companion tool failed: ${e.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
            DebugCommand.ReloadSkills -> {                val pending = goAsync()
                graph.scope.launch {
                    try {
                        graph.startup.await()
                        val result = graph.skills.reload()
                        graph.logSkillProblems(result.skills.size, result.problems)
                    } catch (e: Exception) {
                        Log.w(TAG, "reload-skills: failed: ${e.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "Lily"
    }
}
