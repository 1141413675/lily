package dev.lily.app.home

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

sealed interface HomeRoomDecodeResult {
    data class Ok(
        val room: HomeRoom,
        val invalidAvatarReference: Boolean = false,
        /** 文件是 v1 旧档，读入时做过 Int→Float 迁移。 */
        val migratedFromLegacy: Boolean = false,
    ) : HomeRoomDecodeResult
    data class Invalid(val reason: String) : HomeRoomDecodeResult
    data class UnsupportedVersion(val version: Int) : HomeRoomDecodeResult
    data class RoleMismatch(val expected: String, val actual: String) : HomeRoomDecodeResult
}

/** 房间文件唯一 JSON 出入口；必填字段缺失不得靠默认值变成空房间。 */
object HomeRoomCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val roomRequired = setOf("schemaVersion", "roleId", "roomId", "revision", "items")
    private val itemRequired = setOf("instanceId", "itemId", "x", "y", "rotation")

    fun encode(room: HomeRoom): String = json.encodeToString(room)

    fun decode(text: String, expectedRoleId: String): HomeRoomDecodeResult {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
                ?: return HomeRoomDecodeResult.Invalid("房间根节点不是对象")
        } catch (e: SerializationException) {
            return HomeRoomDecodeResult.Invalid("房间 JSON 无效")
        } catch (e: IllegalArgumentException) {
            return HomeRoomDecodeResult.Invalid("房间 JSON 无效")
        }

        // 旧 schemaVersion=1 迁移：Int 坐标 → Float 坐标（方寸小屋自由摆放）
        val legacyVersion = (root["schemaVersion"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 2
        val migrated = migrateLegacyIntCoords(root)

        roomRequired.firstOrNull { it !in migrated }?.let {
            return HomeRoomDecodeResult.Invalid("缺少房间字段 $it")
        }
        val items = migrated["items"] as? kotlinx.serialization.json.JsonArray
            ?: return HomeRoomDecodeResult.Invalid("items 不是数组")
        items.forEachIndexed { index, element ->
            val obj = element as? JsonObject ?: return HomeRoomDecodeResult.Invalid("第 $index 件家具不是对象")
            itemRequired.firstOrNull { it !in obj }?.let {
                return HomeRoomDecodeResult.Invalid("第 $index 件家具缺少字段 $it")
            }
        }

        val characterJson = migrated["character"] as? JsonObject
        val avatarElement = characterJson?.get("avatar")
        // HomeCharacter.init/Store 会拒绝不完整的 SIT。VRM 旧档的坐姿应安全起身；
        // 即使 avatar 元数据随后被判定非法，也要先保住房间和家具。显式 avatar=null
        // 与无 avatar 的预设角色仍按原规则严格校验。
        val hasCustomAvatarCandidate = avatarElement != null && avatarElement !is kotlinx.serialization.json.JsonNull
        val customSeatNeedsRecovery = hasCustomAvatarCandidate &&
            (characterJson?.get("pose") as? JsonPrimitive)?.contentOrNull == "SIT"
        val characterForDecode = when {
            characterJson == null -> null
            else -> buildMap<String, kotlinx.serialization.json.JsonElement> {
                putAll(characterJson)
                if (avatarElement != null) remove("avatar")
                if (customSeatNeedsRecovery) {
                    put("pose", JsonPrimitive("STAND"))
                    remove("seatInstanceId")
                    remove("seatAnchorX")
                    remove("seatAnchorY")
                }
            }.let(::JsonObject)
        }
        val rootForDecode = if (characterForDecode != null) {
            JsonObject(migrated + ("character" to characterForDecode))
        } else {
            migrated
        }
        var invalidAvatarReference = false
        if (avatarElement != null) {
            invalidAvatarReference = true
            if (avatarElement is JsonObject) {
                val reference = try {
                    json.decodeFromJsonElement(VrmAvatarReference.serializer(), avatarElement)
                } catch (_: Exception) {
                    null
                }
                if (reference != null &&
                    VrmAvatarReference.isValidHash(reference.sha256) &&
                    reference.bytes in 1..VrmAvatarValidator.MAX_BYTES &&
                    reference.specVersion in setOf(0, 1)
                ) {
                    invalidAvatarReference = false
                }
            }
        }

        val decodedWithoutAvatar = try {
            json.decodeFromJsonElement(HomeRoom.serializer(), rootForDecode)
        } catch (e: SerializationException) {
            return HomeRoomDecodeResult.Invalid("房间字段类型或值无效")
        } catch (e: IllegalArgumentException) {
            return HomeRoomDecodeResult.Invalid("房间字段无效")
        }
        val room = if (invalidAvatarReference || avatarElement == null) {
            decodedWithoutAvatar
        } else {
            val reference = try {
                json.decodeFromJsonElement(VrmAvatarReference.serializer(), avatarElement!!)
            } catch (_: Exception) {
                return HomeRoomDecodeResult.Invalid("形象引用无效")
            }
            decodedWithoutAvatar.copy(
                character = decodedWithoutAvatar.character?.copy(avatar = reference),
            )
        }
        if (room.schemaVersion != HomeRoom.CURRENT_SCHEMA_VERSION) {
            return HomeRoomDecodeResult.UnsupportedVersion(room.schemaVersion)
        }
        if (room.roleId != expectedRoleId) {
            return HomeRoomDecodeResult.RoleMismatch(expectedRoleId, room.roleId)
        }
        if (room.roomId.isBlank()) return HomeRoomDecodeResult.Invalid("roomId 为空")
        val ids = room.items.map { it.instanceId }
        if (ids.distinct().size != ids.size) return HomeRoomDecodeResult.Invalid("存在重复 instanceId")
        return HomeRoomDecodeResult.Ok(room, invalidAvatarReference, migratedFromLegacy = legacyVersion < 2)
    }

    /** 只允许安全的角色目录名；禁止点、斜杠和空白，避免把 ../ 等片段带进路径。 */
    fun isValidRoleId(roleId: String): Boolean =
        roleId == HomeRoomStore.PRIMARY_ID ||
            (roleId.length in 1..64 && roleId.matches(Regex("[A-Za-z0-9_-]+")))

    /**
     * 旧 schemaVersion=1 文件里坐标都是 Int（网格）。
     * 方寸小屋升级后需要 Float（自由坐标）。
     * 这里在 JSON 层做迁移：把 items[].x/y/rotation 和 character.x/y/rotation/seatAnchorX/seatAnchorY
     * 从 Int 转成 Float（加 .0），同时把 schemaVersion 升到 2。
     */
    private fun migrateLegacyIntCoords(root: JsonObject): JsonObject {
        val version = (root["schemaVersion"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 2
        if (version >= 2) return root

        fun toFloat(value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
            val content = (value as? JsonPrimitive)?.contentOrNull ?: return value
            val asInt = content.toIntOrNull() ?: return value
            return JsonPrimitive(asInt.toFloat())
        }

        fun JsonObject.migrateItem(): JsonObject {
            val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
            for ((k, v) in this) {
                fields[k] = when (k) {
                    "x", "y", "rotation" -> toFloat(v)
                    else -> v
                }
            }
            return JsonObject(fields)
        }

        fun JsonObject.migrateCharacter(): JsonObject {
            val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
            for ((k, v) in this) {
                fields[k] = when (k) {
                    "x", "y", "rotation", "seatAnchorX", "seatAnchorY" -> toFloat(v)
                    else -> v
                }
            }
            return JsonObject(fields)
        }

        val result = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        for ((k, v) in root) {
            result[k] = when (k) {
                "schemaVersion" -> JsonPrimitive(2)
                "items" -> {
                    val arr = v as? kotlinx.serialization.json.JsonArray
                        ?: return root
                    kotlinx.serialization.json.JsonArray(arr.map { elem ->
                        (elem as? JsonObject)?.migrateItem() ?: elem
                    })
                }
                "character" -> (v as? JsonObject)?.migrateCharacter() ?: v
                else -> v
            }
        }
        return JsonObject(result)
    }
}
