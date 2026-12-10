package dev.lily.app.world.model

import kotlinx.serialization.json.Json

/**
 * 世界文件的序列化配置。
 *
 * - `ignoreUnknownKeys`：老版本 App 读到新字段不炸，只要字段有默认值就能退化；
 * - `encodeDefaults`：写出去的 JSON 字段齐全，方便人眼排查和将来的迁移脚本；
 * - 不开 `prettyPrint`：世界文件是机器读的，体积优先。
 */
object WorldJson {

    val format: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(state: WorldState): String = format.encodeToString(WorldState.serializer(), state)

    fun decode(text: String): WorldState = format.decodeFromString(WorldState.serializer(), text)
}