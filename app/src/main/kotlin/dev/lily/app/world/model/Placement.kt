package dev.lily.app.world.model

/**
 * 摆放规则：一次只判一件，不替玩家做整体规划。
 *
 * 判的顺序固定，谁先命中就报谁，方便玩家看懂「为什么放不下」：
 * 目录存在 → 编号不重复 → 层与支撑匹配 → 边界 → 墙 → 与其它家具碰撞。
 *
 * 这里全是纯函数，输入 [WorldState] 输出新 [WorldState]，不动原对象。
 */
object PlacementRules {

    /** 浮点比较的容差：贴边正好卡住算合法，差一厘米才算越界 */
    const val EPS = 1e-4f

    sealed interface Outcome {
        data class Placed(val state: WorldState, val placed: FurnitureInstance) : Outcome
        data class Rejected(val reason: Reason, val detail: String) : Outcome
    }

    enum class Reason {
        UNKNOWN_ITEM,
        DUPLICATE_ID,
        BAD_LAYER,
        BAD_SUPPORT,
        OUT_OF_BOUNDS,
        OVERLAP_WALL,
        OVERLAP_FURNITURE,
        HAS_DEPENDENTS,
        NOT_FOUND,
    }

    data class Rect(val x: Float, val y: Float, val w: Float, val d: Float) {
        fun overlaps(o: Rect): Boolean =
            x + w > o.x + EPS && o.x + o.w > x + EPS &&
                y + d > o.y + EPS && o.y + o.d > y + EPS

        fun contains(o: Rect): Boolean =
            o.x >= x - EPS && o.y >= y - EPS &&
                o.x + o.w <= x + w + EPS && o.y + o.d <= y + d + EPS
    }

    fun rectOf(entry: CatalogEntry, instance: FurnitureInstance): Rect {
        val (w, d) = entry.footprint(instance.rotation)
        return Rect(instance.x, instance.y, w, d)
    }

    fun rectOf(wall: WallSegment): Rect = Rect(wall.x, wall.y, wall.w, wall.d)

    /** 只判不写，返回 null 表示这件家具在这个位置合法 */
    fun check(state: WorldState, instance: FurnitureInstance): Reason? {
        val entry = WorldCatalog[instance.catalogId] ?: return Reason.UNKNOWN_ITEM
        if (state.furniture.any { it.id == instance.id }) return Reason.DUPLICATE_ID
        return checkAgainst(state, entry, instance, ignoreId = null)
    }

    /** 替换检查用：把自己从现场里摘掉再判 */
    private fun checkAgainst(
        state: WorldState,
        entry: CatalogEntry,
        instance: FurnitureInstance,
        ignoreId: String?,
    ): Reason? {
        val rect = rectOf(entry, instance)

        // 1. 层与支撑必须自洽
        when (entry.layer) {
            ItemLayer.GROUND -> if (instance.support.kind != SupportKind.GROUND) return Reason.BAD_LAYER
            ItemLayer.WALL -> if (instance.support.kind != SupportKind.WALL) return Reason.BAD_LAYER
            ItemLayer.SURFACE -> if (instance.support.kind != SupportKind.SURFACE) return Reason.BAD_LAYER
        }

        // 2. 支撑对象必须存在、同层、且真的托得住
        if (instance.support.kind != SupportKind.GROUND) {
            val hostId = instance.support.hostId
            if (hostId.isEmpty()) return Reason.BAD_SUPPORT
            when (instance.support.kind) {
                SupportKind.SURFACE -> {
                    val host = state.furniture.firstOrNull { it.id == hostId && it.id != ignoreId }
                        ?: return Reason.BAD_SUPPORT
                    val hostEntry = WorldCatalog[host.catalogId] ?: return Reason.BAD_SUPPORT
                    if (host.level != instance.level) return Reason.BAD_SUPPORT
                    if (!hostEntry.supportsSurface) return Reason.BAD_SUPPORT
                    if (!rectOf(hostEntry, host).contains(rect)) return Reason.BAD_SUPPORT
                }
                SupportKind.WALL -> {
                    val wall = state.walls.firstOrNull { it.id == hostId } ?: return Reason.BAD_SUPPORT
                    if (wall.level != instance.level) return Reason.BAD_SUPPORT
                    // 挂墙件必须贴着那面墙
                    if (!rectOf(wall).overlaps(rect)) return Reason.BAD_SUPPORT
                }
                SupportKind.GROUND -> Unit
            }
        }

        // 3. 边界
        if (!state.bounds.contains(rect.x, rect.y, rect.w, rect.d)) return Reason.OUT_OF_BOUNDS

        // 4. 墙：地面件不能穿墙，挂墙件本来就贴墙所以跳过
        if (entry.layer != ItemLayer.WALL) {
            state.walls.forEach { wall ->
                if (wall.level == instance.level && rect.overlaps(rectOf(wall))) {
                    // 门口是可走的，允许门洞里摆东西
                    if (wall.kind != WallKind.DOORWAY) return Reason.OVERLAP_WALL
                }
            }
        }

        // 5. 与其它家具碰撞：地毯、门槛这类可踩的不挡人，也不被挡
        if (!entry.walkable) {
            state.furniture.forEach { other ->
                if (other.id == ignoreId) return@forEach
                val otherEntry = WorldCatalog[other.catalogId] ?: return@forEach
                if (otherEntry.walkable) return@forEach
                // 台面小件必然与自己的宿主重叠，不算碰撞
                if (other.id == instance.support.hostId) return@forEach
                if (other.level != instance.level) return@forEach
                if (rect.overlaps(rectOf(otherEntry, other))) return Reason.OVERLAP_FURNITURE
            }
        }
        return null
    }

    /** 摆一件新家具 */
    fun place(
        state: WorldState,
        catalogId: String,
        x: Float,
        y: Float,
        rotation: Rotation = Rotation.R0,
        support: Support = Support(),
        instanceId: String? = null,
        level: Int = 0,
    ): Outcome {
        val entry = WorldCatalog[catalogId]
            ?: return Outcome.Rejected(Reason.UNKNOWN_ITEM, "目录里没有 $catalogId")
        val id = instanceId ?: nextId(state, catalogId)
        val instance = FurnitureInstance(
            id = id,
            catalogId = catalogId,
            x = x,
            y = y,
            rotation = rotation,
            level = level,
            support = support,
        )
        val reason = check(state, instance)
        if (reason != null) return Outcome.Rejected(reason, describe(reason, instance, entry))
        return Outcome.Placed(state.edited { it.copy(furniture = it.furniture + instance) }, instance)
    }

    /** 原地改位置/朝向，失败时原状态不动 */
    fun modify(state: WorldState, instanceId: String, block: (FurnitureInstance) -> FurnitureInstance): Outcome {
        val old = state.furnitureById(instanceId)
            ?: return Outcome.Rejected(Reason.NOT_FOUND, "找不到 $instanceId")
        val next = block(old)
        val entry = WorldCatalog[next.catalogId]
            ?: return Outcome.Rejected(Reason.UNKNOWN_ITEM, "目录里没有 ${next.catalogId}")
        val reason = checkAgainst(state, entry, next, ignoreId = instanceId)
        if (reason != null) return Outcome.Rejected(reason, describe(reason, next, entry))

        val moved = state.edited {
            it.copy(furniture = it.furniture.map { f -> if (f.id == instanceId) next else f })
        }
        // 支撑它的东西被挪了，上面的小件要跟着挪
        val shifted = dependentsOf(moved, instanceId).fold(moved) { acc, child ->
            val dx = next.x - old.x
            val dy = next.y - old.y
            acc.copy(furniture = acc.furniture.map {
                if (it.id == child.id) it.copy(x = it.x + dx, y = it.y + dy) else it
            })
        }
        return Outcome.Placed(shifted, next)
    }

    /**
     * 拆一件。上面还压着东西时默认拒绝——按「移除只影响指定实例」，
     * 想连带拆掉得显式给 [cascade]。
     */
    fun remove(state: WorldState, instanceId: String, cascade: Boolean = false): Outcome {
        val target = state.furnitureById(instanceId)
            ?: return Outcome.Rejected(Reason.NOT_FOUND, "找不到 $instanceId")
        val dependents = dependentsOf(state, instanceId)
        if (dependents.isNotEmpty() && !cascade) {
            return Outcome.Rejected(
                Reason.HAS_DEPENDENTS,
                "上面还放着 ${dependents.size} 件：${dependents.joinToString { it.catalogId }}",
            )
        }
        val dead = mutableSetOf(instanceId)
        if (cascade) {
            var frontier = dependents.map { it.id }
            while (frontier.isNotEmpty()) {
                val fresh = frontier.filter { dead.add(it) }
                frontier = fresh.flatMap { hostId ->
                    state.furniture.filter { it.support.hostId == hostId }.map { it.id }
                }
            }
        }
        return Outcome.Placed(
            state.edited { it.copy(furniture = it.furniture.filter { f -> f.id !in dead }) },
            target,
        )
    }

    fun dependentsOf(state: WorldState, hostId: String): List<FurnitureInstance> =
        state.furniture.filter { it.support.hostId == hostId && it.support.kind != SupportKind.GROUND }

    /** 自动编号：目录 id 加两位序号，跳过已占用的 */
    private fun nextId(state: WorldState, catalogId: String): String {
        var n = 1
        while (state.furniture.any { it.id == "$catalogId-$n" }) n++
        return "$catalogId-$n"
    }

    private fun describe(reason: Reason, instance: FurnitureInstance, entry: CatalogEntry): String {
        val (w, d) = entry.footprint(instance.rotation)
        val where = "${instance.catalogId}@(${instance.x},${instance.y}) ${w}×${d} ${instance.rotation}"
        return when (reason) {
            Reason.UNKNOWN_ITEM -> "目录里没有 ${instance.catalogId}"
            Reason.DUPLICATE_ID -> "编号 ${instance.id} 已被占用"
            Reason.BAD_LAYER -> "$where 的层是 ${entry.layer}，支撑却是 ${instance.support.kind}"
            Reason.BAD_SUPPORT -> "$where 找不到合适的支撑 ${instance.support.hostId}"
            Reason.OUT_OF_BOUNDS -> "$where 超出世界 ${instance.level} 层边界"
            Reason.OVERLAP_WALL -> "$where 撞到墙"
            Reason.OVERLAP_FURNITURE -> "$where 和其它家具重叠"
            Reason.HAS_DEPENDENTS -> "$where 上还压着东西"
            Reason.NOT_FOUND -> "找不到 ${instance.id}"
        }
    }
}