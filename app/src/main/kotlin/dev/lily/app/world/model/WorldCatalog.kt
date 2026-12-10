package dev.lily.app.world.model

/**
 * 首版物品目录，37 件。
 *
 * 分工（docs/world/assets.md 的三类来源）：
 *  - HAND：自绘程序化精灵，透视由代码保证，随时可改；
 *  - AI：阶段 0 流水线产出，只用在不需要严格透视的独立家具上（床/桌/沙发三件）；
 *  - CC0：第三方素材，谁引进来谁登记 manifest。
 *
 * 尺寸按 32px/米 定，取真人可用尺寸：椅面 0.45、桌高 0.75、床 2.0 长、门洞 0.9 宽。
 */
object WorldCatalog {

    /** 默认贴墙/靠前站位距离：交互点离物件外沿 0.35 米，够一个人站 */
    private const val REACH = 0.35f

    private fun front(w: Float, d: Float): List<InteractPoint> =
        listOf(InteractPoint(w / 2f, d + REACH, Facing.NORTH))

    private fun frontAndBack(w: Float, d: Float): List<InteractPoint> = listOf(
        InteractPoint(w / 2f, d + REACH, Facing.NORTH),
        InteractPoint(w / 2f, -REACH, Facing.SOUTH),
    )

    private fun sideOfBed(w: Float, d: Float): List<InteractPoint> = listOf(
        InteractPoint(w / 2f, d + REACH, Facing.NORTH),
        InteractPoint(w + REACH, d / 2f, Facing.WEST),
    )

    val all: List<CatalogEntry> = listOf(

        // ── 座椅 5 ──
        CatalogEntry(
            "chair-wood", "木椅", 0.45f, 0.45f, 0.9f, ItemLayer.GROUND, ItemCategory.SEATING,
            InteractionType.SIT, front(0.45f, 0.45f), "proc:chair", AssetSource.HAND,
        ),
        CatalogEntry(
            "chair-office", "办公椅", 0.55f, 0.55f, 1.1f, ItemLayer.GROUND, ItemCategory.SEATING,
            InteractionType.SIT, front(0.55f, 0.55f), "proc:chair-office", AssetSource.HAND,
        ),
        CatalogEntry(
            "stool", "圆凳", 0.35f, 0.35f, 0.45f, ItemLayer.GROUND, ItemCategory.SEATING,
            InteractionType.SIT, front(0.35f, 0.35f), "proc:stool", AssetSource.HAND,
        ),
        CatalogEntry(
            "sofa-two", "双人沙发", 1.8f, 0.9f, 0.8f, ItemLayer.GROUND, ItemCategory.SEATING,
            InteractionType.SIT, front(1.8f, 0.9f), "asset:world/furniture/sofa.png",
            AssetSource.AI, "furniture-ai-2026-12",
        ),
        CatalogEntry(
            "armchair", "扶手椅", 0.9f, 0.85f, 0.8f, ItemLayer.GROUND, ItemCategory.SEATING,
            InteractionType.SIT, front(0.9f, 0.85f), "proc:armchair", AssetSource.HAND,
        ),

        // ── 桌子 4 ──
        CatalogEntry(
            "table-dining", "方形餐桌", 1.2f, 0.8f, 0.75f, ItemLayer.GROUND, ItemCategory.TABLE,
            InteractionType.SURFACE, front(1.2f, 0.8f), "asset:world/furniture/table.png",
            AssetSource.AI, "furniture-ai-2026-12", supportsSurface = true,
        ),
        CatalogEntry(
            "table-coffee", "茶几", 1.0f, 0.6f, 0.4f, ItemLayer.GROUND, ItemCategory.TABLE,
            InteractionType.SURFACE, front(1.0f, 0.6f), "proc:table-coffee", AssetSource.HAND,
            supportsSurface = true,
        ),
        CatalogEntry(
            "desk", "书桌", 1.4f, 0.7f, 0.75f, ItemLayer.GROUND, ItemCategory.TABLE,
            InteractionType.SURFACE, front(1.4f, 0.7f), "proc:desk", AssetSource.HAND,
            supportsSurface = true,
        ),
        CatalogEntry(
            "counter-kitchen", "厨房操作台", 1.6f, 0.6f, 0.9f, ItemLayer.GROUND, ItemCategory.TABLE,
            InteractionType.SURFACE, front(1.6f, 0.6f), "proc:counter", AssetSource.HAND,
            supportsSurface = true,
        ),

        // ── 床 2 ──
        CatalogEntry(
            "bed-single", "单人床", 1.0f, 2.0f, 0.5f, ItemLayer.GROUND, ItemCategory.BED,
            InteractionType.LIE, sideOfBed(1.0f, 2.0f), "asset:world/furniture/bed.png",
            AssetSource.AI, "furniture-ai-2026-12", supportsSurface = true,
        ),
        CatalogEntry(
            "bed-double", "双人床", 1.5f, 2.0f, 0.5f, ItemLayer.GROUND, ItemCategory.BED,
            InteractionType.LIE, sideOfBed(1.5f, 2.0f), "proc:bed-double", AssetSource.HAND,
            supportsSurface = true,
        ),

        // ── 收纳 6 ──
        CatalogEntry(
            "wardrobe", "衣柜", 1.2f, 0.6f, 2.1f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(1.2f, 0.6f), "proc:wardrobe", AssetSource.HAND,
        ),
        CatalogEntry(
            "bookshelf", "书架", 1.0f, 0.35f, 1.9f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(1.0f, 0.35f), "proc:bookshelf", AssetSource.HAND,
        ),
        CatalogEntry(
            "drawer", "抽屉柜", 0.8f, 0.45f, 0.9f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(0.8f, 0.45f), "proc:drawer", AssetSource.HAND,
            supportsSurface = true,
        ),
        CatalogEntry(
            "fridge", "冰箱", 0.7f, 0.7f, 1.8f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(0.7f, 0.7f), "proc:fridge", AssetSource.HAND,
        ),
        CatalogEntry(
            "cabinet-kitchen", "厨房吊柜", 1.0f, 0.5f, 0.85f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(1.0f, 0.5f), "proc:cabinet", AssetSource.HAND,
            supportsSurface = true,
        ),
        CatalogEntry(
            "shoe-rack", "鞋架", 0.9f, 0.35f, 0.7f, ItemLayer.GROUND, ItemCategory.STORAGE,
            InteractionType.STORE, front(0.9f, 0.35f), "proc:shoe-rack", AssetSource.HAND,
        ),

        // ── 厨房 3 ──
        CatalogEntry(
            "stove", "灶台", 0.75f, 0.6f, 0.9f, ItemLayer.GROUND, ItemCategory.KITCHEN,
            InteractionType.USE, front(0.75f, 0.6f), "proc:stove", AssetSource.HAND,
            supportsSurface = true,
        ),
        CatalogEntry(
            "sink", "洗手池", 0.6f, 0.55f, 0.9f, ItemLayer.GROUND, ItemCategory.KITCHEN,
            InteractionType.USE, front(0.6f, 0.55f), "proc:sink", AssetSource.HAND,
        ),
        CatalogEntry(
            "microwave", "微波炉", 0.5f, 0.4f, 0.3f, ItemLayer.SURFACE, ItemCategory.KITCHEN,
            InteractionType.USE, emptyList(), "proc:microwave", AssetSource.HAND,
        ),

        // ── 电器 3 ──
        CatalogEntry(
            "washer", "洗衣机", 0.6f, 0.6f, 0.85f, ItemLayer.GROUND, ItemCategory.APPLIANCE,
            InteractionType.USE, front(0.6f, 0.6f), "proc:washer", AssetSource.HAND,
        ),
        CatalogEntry(
            "shower", "淋浴间", 0.9f, 0.9f, 2.0f, ItemLayer.GROUND, ItemCategory.APPLIANCE,
            InteractionType.USE, front(0.9f, 0.9f), "proc:shower", AssetSource.HAND,
        ),
        CatalogEntry(
            "toilet", "马桶", 0.4f, 0.65f, 0.75f, ItemLayer.GROUND, ItemCategory.APPLIANCE,
            InteractionType.USE, front(0.4f, 0.65f), "proc:toilet", AssetSource.HAND,
        ),

        // ── 影音 3 ──
        CatalogEntry(
            "tv", "电视", 1.2f, 0.25f, 0.7f, ItemLayer.GROUND, ItemCategory.MEDIA,
            InteractionType.USE, front(1.2f, 0.25f), "proc:tv", AssetSource.HAND,
        ),
        CatalogEntry(
            "projector", "投影仪", 0.3f, 0.3f, 0.15f, ItemLayer.SURFACE, ItemCategory.MEDIA,
            InteractionType.USE, emptyList(), "proc:projector", AssetSource.HAND,
        ),
        CatalogEntry(
            "speaker", "音箱", 0.25f, 0.25f, 1.0f, ItemLayer.GROUND, ItemCategory.MEDIA,
            InteractionType.USE, front(0.25f, 0.25f), "proc:speaker", AssetSource.HAND,
        ),

        // ── 灯 2 ──
        CatalogEntry(
            "lamp-floor", "落地灯", 0.35f, 0.35f, 1.6f, ItemLayer.GROUND, ItemCategory.LIGHT,
            InteractionType.USE, front(0.35f, 0.35f), "proc:lamp", AssetSource.HAND,
        ),
        CatalogEntry(
            "lamp-desk", "台灯", 0.2f, 0.2f, 0.45f, ItemLayer.SURFACE, ItemCategory.LIGHT,
            InteractionType.USE, emptyList(), "proc:lamp-desk", AssetSource.HAND,
        ),

        // ── 装饰 3 ──
        CatalogEntry(
            "plant-pot", "盆栽", 0.4f, 0.4f, 0.8f, ItemLayer.GROUND, ItemCategory.DECOR,
            InteractionType.NONE, emptyList(), "proc:plant", AssetSource.HAND,
        ),
        CatalogEntry(
            "rug", "地毯", 2.0f, 1.4f, 0.02f, ItemLayer.GROUND, ItemCategory.DECOR,
            InteractionType.NONE, emptyList(), "proc:rug", AssetSource.HAND, walkable = true,
        ),
        CatalogEntry(
            "poster", "挂画", 0.5f, 0.05f, 0.7f, ItemLayer.WALL, ItemCategory.DECOR,
            InteractionType.NONE, emptyList(), "proc:poster", AssetSource.HAND,
        ),

        // ── 门窗 2 ──
        CatalogEntry(
            "door", "门", 0.9f, 0.15f, 2.0f, ItemLayer.WALL, ItemCategory.FITTING,
            InteractionType.PASS, frontAndBack(0.9f, 0.15f), "proc:door", AssetSource.HAND,
            walkable = true,
        ),
        CatalogEntry(
            "window", "窗", 1.0f, 0.15f, 1.2f, ItemLayer.WALL, ItemCategory.FITTING,
            InteractionType.NONE, emptyList(), "proc:window", AssetSource.HAND,
        ),

        // ── 室外 4 ──
        CatalogEntry(
            "street-lamp", "路灯", 0.3f, 0.3f, 4.0f, ItemLayer.GROUND, ItemCategory.OUTDOOR,
            InteractionType.USE, front(0.3f, 0.3f), "proc:street-lamp", AssetSource.HAND,
        ),
        CatalogEntry(
            "bench", "长椅", 1.5f, 0.5f, 0.45f, ItemLayer.GROUND, ItemCategory.OUTDOOR,
            InteractionType.SIT, front(1.5f, 0.5f), "proc:bench", AssetSource.HAND,
        ),
        CatalogEntry(
            "tree", "树", 1.2f, 1.2f, 3.5f, ItemLayer.GROUND, ItemCategory.OUTDOOR,
            InteractionType.NONE, emptyList(), "proc:tree", AssetSource.HAND,
        ),
        CatalogEntry(
            "flower-bed", "花坛", 1.0f, 0.6f, 0.3f, ItemLayer.GROUND, ItemCategory.OUTDOOR,
            InteractionType.NONE, emptyList(), "proc:flower-bed", AssetSource.HAND,
        ),
    )

    private val byId = all.associateBy { it.id }

    operator fun get(id: String): CatalogEntry? = byId[id]

    fun require(id: String): CatalogEntry =
        byId[id] ?: error("物品目录里没有 $id")

    fun byCategory(category: ItemCategory): List<CatalogEntry> = all.filter { it.category == category }
}