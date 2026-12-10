package dev.lily.app.home

/** WebView 自定义模型请求的唯一授权规则；不接受 JS 传入的目录或任意路径。 */
object HomeAvatarRequest {
    const val PREFIX = "avatar/"

    fun authorizedHash(path: String?, allowedHashes: Set<String>): String? {
        if (path == null || !path.startsWith(PREFIX)) return null
        val relative = path.removePrefix(PREFIX)
        if (relative.count { it == '/' } != 0 || !relative.endsWith(".vrm")) return null
        if ('\\' in relative || relative.isBlank() || "." in relative.split('/')) return null
        val hash = relative.removeSuffix(".vrm")
        if (!VrmAvatarReference.isValidHash(hash) || hash !in allowedHashes) return null
        return hash
    }
}
