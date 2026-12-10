package dev.lily.app.home

import dev.lily.app.storage.AtomicFile
import java.io.File

sealed interface HomeRoomLoadResult {
    data class Loaded(
        val room: HomeRoom,
        val fromDisk: Boolean,
        val avatarWarning: String? = null,
    ) : HomeRoomLoadResult
    data class Invalid(val reason: String) : HomeRoomLoadResult
}

/**
 * 每个角色一个 room.json。主角色沿用 files/home，其他角色沿用 files/agents/<id>/home。
 * 房间存储独立于聊天、人设和钱包；写失败返回 false，由上层显示错误。
 */
class HomeRoomStore(
    private val filesDir: File,
    internal val avatarStore: VrmAvatarStore = VrmAvatarStore(filesDir),
) {
    private fun lockFor(roleId: String): Any {
        val key = fileFor(roleId).canonicalFile.path
        synchronized(HomeRoomStore::class.java) {
            return companionLocks.getOrPut(key) { Any() }
        }
    }

    fun fileFor(roleId: String): File {
        require(HomeRoomCodec.isValidRoleId(roleId)) { "非法 roleId" }
        val base = if (roleId == PRIMARY_ID) filesDir else File(filesDir, "agents/$roleId")
        return File(File(base, "home"), "room.json")
    }

    fun load(roleId: String): HomeRoomLoadResult = synchronized(lockFor(roleId)) {
        val file = fileFor(roleId)
        if (!file.isFile) {
            return HomeRoomLoadResult.Loaded(HomeCatalog.initialRoom(roleId), fromDisk = false)
        }
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return HomeRoomLoadResult.Invalid("房间文件无法读取：${e.javaClass.simpleName}")
        }
        return when (val decoded = HomeRoomCodec.decode(text, roleId)) {
            is HomeRoomDecodeResult.Ok -> {
                // 只对 v1 旧档做坐姿降级；v2 的坐姿是用户真实状态，不能每次加载都抹掉。
                val base = if (decoded.migratedFromLegacy) {
                    recoverLegacySeatAnchor(decoded.room)
                } else {
                    decoded.room
                }
                val room = recoverUnsupportedCustomSeat(base)
                val invalid = validateStoredLayout(room)
                if (invalid != null) {
                    HomeRoomLoadResult.Invalid(invalid)
                } else {
                    val avatar = room.character?.avatar
                    val avatarValid = avatar == null ||
                        (!decoded.invalidAvatarReference && avatarStore.verify(roleId, avatar))
                    val needsAvatarFallback = avatar != null || decoded.invalidAvatarReference
                    val forceAvatarWarning = decoded.invalidAvatarReference
                    val safeRoom = if (avatarValid) room else room.copy(
                        character = room.character?.copy(
                            appearance = "lily",
                            avatar = null,
                            pose = CharacterPose.STAND,
                            seatInstanceId = null,
                            seatAnchorX = null,
                            seatAnchorY = null,
                        ),
                    )
                    HomeRoomLoadResult.Loaded(
                        safeRoom,
                        fromDisk = true,
                        avatarWarning = when {
                            forceAvatarWarning -> "自定义形象信息无效，已暂时使用内置预设；原房间文件未改动"
                            avatarValid -> null
                            needsAvatarFallback -> "自定义形象文件无法读取，已暂时使用内置预设；重新导入即可恢复"
                            else -> null
                        },
                    )
                }
            }
            is HomeRoomDecodeResult.Invalid -> HomeRoomLoadResult.Invalid(decoded.reason)
            is HomeRoomDecodeResult.RoleMismatch -> HomeRoomLoadResult.Invalid(decoded.expected + " / " + decoded.actual)
            is HomeRoomDecodeResult.UnsupportedVersion -> HomeRoomLoadResult.Invalid("不支持的房间版本 ${decoded.version}")
        }
    }

    /**
     * [expectedRevision] 是调用方开始编辑时的已保存版本；[room] 可以包含多步尚未保存的编辑。
     * 首次无文件时 expectedRevision=0，初始样板 room.revision=0，保存后 revision=1。
     */
    fun save(roleId: String, expectedRevision: Long, room: HomeRoom): Boolean = synchronized(lockFor(roleId)) {
        val avatar = room.character?.avatar
        if (avatar != null && !avatarStore.verify(roleId, avatar)) return false
        if (room.roleId != roleId || room.revision < expectedRevision) return false
        val current = load(roleId)
        val currentRevision = when (current) {
            is HomeRoomLoadResult.Loaded -> current.room.revision
            is HomeRoomLoadResult.Invalid -> return false
        }
        if (currentRevision != expectedRevision) return false
        if (validateStoredLayout(room) != null) return false
        if (!AtomicFile.write(fileFor(roleId), HomeRoomCodec.encode(room))) return false
        val savedHashes = setOfNotNull(room.character?.avatar?.sha256)
        avatarStore.cleanup(roleId, savedHashes)
        return true
    }

    /**
     * 旧开发档可能使用旧沙发朝向/锚点（schemaVersion 1）。
     * 读取时如果是 schema 1 且有坐姿，在内存中安全改为站立。
     */
    private fun recoverLegacySeatAnchor(room: HomeRoom): HomeRoom {
        val character = room.character ?: return room
        if (character.pose != CharacterPose.SIT) return room
        // 旧 schema 的坐标是 Int，可能已经无法正确解析——直接恢复站立
        val stood = room.copy(
            character = character.copy(
                pose = CharacterPose.STAND,
                seatInstanceId = null,
                seatAnchorX = null,
                seatAnchorY = null,
            ),
        )
        // 旧沙发占位和新布局不同，恢复站立后可能落在家具里：挪到最近的空位。
        val placements = HomeRoomRules.allPlacements(room, HomeCatalog.byId)
        if (!HomeRoomRules.characterCollides(placements, character.x, character.y)) return stood
        val (freeX, freeY) = freeStandPoint(placements, character.x, character.y)
        return stood.copy(character = stood.character!!.copy(x = freeX, y = freeY))
    }

    /** 从旧位置向外找最近的、不与家具重叠的站立点。 */
    private fun freeStandPoint(
        placements: List<Pair<FurnitureDefinition, PlacedFurniture>>,
        fromX: Float,
        fromY: Float,
    ): Pair<Float, Float> {
        val step = 0.5f
        for (ring in 0..16) {
            for (dx in -ring..ring) {
                for (dy in -ring..ring) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != ring) continue
                    val x = (fromX + dx * step).coerceIn(0f, HomeRoomRules.ROOM_WIDTH)
                    val y = (fromY + dy * step).coerceIn(0f, HomeRoomRules.ROOM_DEPTH)
                    if (!HomeRoomRules.characterCollides(placements, x, y)) return x to y
                }
            }
        }
        return HomeRoomRules.ROOM_WIDTH / 2 to HomeRoomRules.ROOM_DEPTH / 2
    }

    /** VRM 坐姿尚未适配；读取旧开发档时只在内存恢复站立，不立即覆写原文件。 */
    private fun recoverUnsupportedCustomSeat(room: HomeRoom): HomeRoom {
        val character = room.character ?: return room
        if (character.avatar == null || character.pose != CharacterPose.SIT) return room
        return room.copy(
            character = character.copy(
                pose = CharacterPose.STAND,
                seatInstanceId = null,
                seatAnchorX = null,
                seatAnchorY = null,
            ),
        )
    }

    /**
     * 方寸小屋风格：AABB 自由坐标校验（不再是网格）。
     * - 墙挂家具（picture 等）允许放任意位置（之前强制 y=0 不合理）
     * - 家具不能互相重叠
     * - 角色不能站在家具里
     */
    private fun validateStoredLayout(room: HomeRoom): String? {
        // 1. 家具基本校验
        val placements = mutableListOf<Pair<FurnitureDefinition, PlacedFurniture>>()
        for (item in room.items) {
            val definition = HomeCatalog.byId[item.itemId] ?: return "未知家具 ${item.itemId}"
            if (!HomeRoomRules.inBounds(item.x, item.y)) return "家具 ${item.instanceId} 越界"
            placements.add(definition to item)
        }
        // 2. AABB 重叠检查
        if (HomeRoomRules.itemsOverlap(placements)) {
            return "家具重叠，请检查 ${room.items.map { it.instanceId }}"
        }
        // 3. 角色校验
        val character = room.character ?: return null
        if (character.appearance !in HomeCatalog.characterAppearances) return "未知角色外观"
        character.avatar?.let { avatar ->
            if (!VrmAvatarReference.isValidHash(avatar.sha256)) return "自定义形象引用无效"
            if (avatar.bytes !in 1..VrmAvatarValidator.MAX_BYTES || avatar.specVersion !in setOf(0, 1)) {
                return "自定义形象元数据无效"
            }
        }
        if (!HomeRoomRules.inBounds(character.x, character.y)) return "角色越界"
        // 角色不能站在非座位家具里
        if (character.pose == CharacterPose.STAND) {
            if (HomeRoomRules.characterCollides(placements, character.x, character.y)) {
                return "角色站在家具里"
            }
        }
        // 坐姿校验
        if (character.pose == CharacterPose.SIT) {
            val seatId = character.seatInstanceId ?: return "角色坐姿缺少座椅"
            val seat = room.items.firstOrNull { it.instanceId == seatId } ?: return "角色座椅不存在"
            if (HomeCatalog.byId[seat.itemId]?.layer == FurnitureLayer.WALL) return "座椅类型错误"
            val anchorX = character.seatAnchorX ?: return "坐姿缺少锚点 X"
            val anchorY = character.seatAnchorY ?: return "坐姿缺少锚点 Y"
            // 锚点应该在座椅前方附近（按真实进深算，家具越大退得越远）
            val depth = HomeCatalog.byId[seat.itemId]?.depth?.toFloat() ?: 1f
            val (frontX, frontY) = HomeRoomRules.seatFrontPoint(seat, depth)
            val dist = kotlin.math.sqrt((anchorX - frontX) * (anchorX - frontX) + (anchorY - frontY) * (anchorY - frontY))
            if (dist > 1.5f) return "座位锚点无效"
        }
        return null
    }

    /** 用户明确重置时才允许覆盖坏文件或旧布局。 */
    fun replaceUnsafeForReset(roleId: String, room: HomeRoom): Boolean = synchronized(lockFor(roleId)) {
        if (room.roleId != roleId) return false
        AtomicFile.write(fileFor(roleId), HomeRoomCodec.encode(room))
    }

    companion object {
        const val PRIMARY_ID = "primary"

        /** 同一进程内即使 Factory/预览页创建多个 Store，也按规范路径串行化同一房间。 */
        private val companionLocks = HashMap<String, Any>()
    }
}
