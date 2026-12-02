package dev.lily.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 用户能看懂的错误分类；界面按它给不同的下一步。 */
enum class ApiErrorKind { AUTH, QUOTA, PARAM, MODEL, SERVER, NETWORK, UNKNOWN }

/**
 * 一次接口失败的「可展示」结果。只保留服务端 message 与一句建议，
 * 不携带原始 JSON / 请求头，避免把 Key 或整段报文带到界面和日志。
 */
data class ApiFailure(
    val kind: ApiErrorKind,
    val statusCode: Int?,
    val serverMessage: String?,
    val advice: String,
    val field: String? = null,
) {
    /** 例：语音合成失败（HTTP 401）：Token is invalid.。Key 无效…… */
    fun message(prefix: String): String = buildString {
        append(prefix)
        statusCode?.let { append("（HTTP ").append(it).append("）") }
        if (!serverMessage.isNullOrBlank()) append("：").append(serverMessage)
        if (advice.isNotBlank()) {
            if (!serverMessage.isNullOrBlank() && !serverMessage.endsWith("。")) append("。")
            append(advice)
        }
    }
}

/**
 * 把各家 provider 的错误响应收敛成同一种说法：
 * 401/403 → Key，429 → 额度/频率，400/422 → 具体字段，404 → 地址/模型名，5xx → 稍后重试。
 * 只解析常见信封（OpenAI / Anthropic / 火山 / 硅基 / DashScope），不把原始 JSON 抛给用户。
 */
object ApiErrors {
    private val json = Json { ignoreUnknownKeys = true }

    fun explain(status: Int?, body: String?, service: String): ApiFailure {
        val message = extractMessage(body)
        // 同时看原始 body 与 message：各家把错误码放在 code / type / error.code 里。
        val lowered = (body.orEmpty() + " " + message.orEmpty()).lowercase()
        val field = fieldOf(lowered)
        val kind = when {
            // 先按错误码/文案判定，避免「未开通」「欠费」被 400/403 误判成参数或权限问题。
            hasAny(lowered, "accountoverdue", "arrears", "overdue", "insufficient balance", "insufficient_quota",
                "欠费", "余额不足") -> ApiErrorKind.QUOTA
            hasAny(lowered, "modelnotopen", "model not open", "model not activated", "not activated",
                "not enabled", "未开通", "未激活") -> ApiErrorKind.MODEL
            hasAny(lowered, "invalidendpointormodel", "modelnotfound", "model not found", "model not exist",
                "does not exist", "模型不存在") -> ApiErrorKind.MODEL
            status == 401 || status == 403 -> ApiErrorKind.AUTH
            status == 402 || status == 429 -> ApiErrorKind.QUOTA
            status == 400 || status == 422 -> ApiErrorKind.PARAM
            status == 404 -> ApiErrorKind.MODEL
            status == 408 -> ApiErrorKind.NETWORK
            status != null && status in 500..599 -> ApiErrorKind.SERVER
            // 没有 HTTP 状态码（例如豆包 WebSocket 错误帧）时按 message 兜底。
            status == null && message != null -> when {
                lowered.contains("401") || lowered.contains("unauthorized") ||
                    lowered.contains("invalid api key") || lowered.contains("token is invalid") ||
                    lowered.contains("authentication") -> ApiErrorKind.AUTH
                lowered.contains("quota") || lowered.contains("limit") || lowered.contains("balance") ->
                    ApiErrorKind.QUOTA
                lowered.contains("cannot unmarshal") || lowered.contains("invalid") &&
                    lowered.contains("field") -> ApiErrorKind.PARAM
                else -> ApiErrorKind.UNKNOWN
            }
            else -> ApiErrorKind.UNKNOWN
        }
        return ApiFailure(kind, status, message, advice(kind, status, service, field, lowered), field)
    }

    /** 从各家错误信封里只取 message 文本；拿不到就返回 null，绝不回传整段 body。 */
    fun extractMessage(body: String?): String? {
        val raw = body?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (!raw.startsWith("{") && !raw.startsWith("[")) {
            // 纯文本错误（如 "Token is invalid."）可以展示，但压成一行并限长。
            return raw.lineSequence().firstOrNull()?.take(200)?.ifBlank { null }
        }
        return runCatching {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return null
            val error = root["error"]
            when (error) {
                is JsonObject -> error.string("message") ?: error.string("msg") ?: error.string("code")
                is JsonPrimitive -> error.contentOrNull
                else -> root.string("message") ?: root.string("msg") ?: root.string("error_msg")
                    ?: (root["error"] as? JsonPrimitive)?.contentOrNull
            }
        }.getOrNull()?.take(300)?.ifBlank { null }
    }

    private fun fieldOf(lowered: String): String? = FIELDS.firstOrNull { (key, _) -> key in lowered }?.second

    private fun advice(
        kind: ApiErrorKind,
        status: Int?,
        service: String,
        field: String?,
        lowered: String,
    ): String = when (kind) {
        ApiErrorKind.AUTH -> when {
            hasAny(lowered, "whitelist", "white list", "白名单", "ip address", "source ip", "client ip",
                "not in the allowed list", "ip is not allowed") ->
                "IP 白名单不通过：当前网络不在 $service 控制台配置的允许列表里，请把本机出口 IP 加进去，或关闭 IP 白名单后重试。"
            status == 403 ->
                "这个 Key 没有该模型的权限：请到 $service 控制台确认 Key 已绑定该模型、且项目/地域一致。"
            else ->
                "Key 无效或已失效：请到 $service 控制台重新复制 Key；不同厂商的 Key 不能混用。"
        }
        ApiErrorKind.QUOTA -> when {
            status == 402 || hasAny(lowered, "balance", "arrears", "overdue", "欠费", "余额") ->
                "$service 账户欠费或余额不足，请先充值；充值后仍有延迟可稍等几分钟。"
            hasAny(lowered, "concurrency", "并发", "concurrent") ->
                "$service 并发数超限：同一时间请求太多，请降低并发或稍后再试。"
            status == 429 ->
                "$service 触发限流（RPM/TPM 或并发超限）：请稍后重试；经常出现可到控制台提高配额。"
            else ->
                "$service 额度或频率超限：请检查余额/配额，或稍后再试。"
        }
        ApiErrorKind.PARAM ->
            "请求参数与该模型不匹配：请检查${field ?: "模型名、音色与音频格式"}。"
        ApiErrorKind.MODEL -> when {
            hasAny(lowered, "not activated", "not enabled", "not open", "未开通") ->
                "该模型尚未开通：请到 $service 控制台开通这个模型（或确认账号已实名/已同意条款）后重试。"
            status == 404 || hasAny(lowered, "not found", "does not exist", "不存在") ->
                "模型不存在，或 Key 建在别的项目中：请确认模型 ID 属于当前厂商与地域，且 Key 与模型在同一个项目。"
            else ->
                "接口地址或模型名不对。请检查 Base URL 与模型名是否属于当前厂商。"
        }
        ApiErrorKind.SERVER ->
            "$service 服务端暂时不可用，请稍后重试；持续失败可换一个模型或厂商。"
        ApiErrorKind.NETWORK ->
            "网络不可达或超时。请检查网络、代理与 Base URL 是否可访问。"
        ApiErrorKind.UNKNOWN ->
            "请检查 Base URL、模型名和 Key 是否都属于 $service。"
    }

    private fun hasAny(lowered: String, vararg keys: String): Boolean = keys.any { it in lowered }

    private val FIELDS = listOf(
        "additions" to "表演指令字段 additions（2.0 要求是字符串）",
        "speaker" to "Speaker 音色 ID",
        "voice_type" to "Speaker 音色 ID",
        "voice" to "音色 ID",
        "resource" to "Resource ID",
        "sample_rate" to "采样率",
        "audio_params" to "音频参数",
        "format" to "音频格式",
        "model" to "模型名",
        "text" to "文本内容",
    )

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
