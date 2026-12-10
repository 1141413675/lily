package dev.lily.app.home

/**
 * 首版样板家具。模型来自 KayKit Furniture Bits 1.0（CC0），
 * footprint 按官方 glTF 包围盒以 1 米网格向上取整。
 */
object HomeCatalog {
    val characterAppearances = mapOf(
        "lily" to "models/characters/character_lily.glb",
        "rogue" to "models/characters/character_rogue.glb",
        "knight" to "models/characters/character_knight.glb",
    )

    val items: List<FurnitureDefinition> = listOf(
        FurnitureDefinition("bed_single", "单人床", "models/bed_single_A.glb", 2, 3),
        FurnitureDefinition("couch", "沙发", "models/couch.glb", 3, 2),
        FurnitureDefinition("armchair", "扶手椅", "models/armchair.glb", 2, 2),
        FurnitureDefinition("table_low", "矮桌", "models/table_low.glb", 3, 2),
        FurnitureDefinition("shelf_small", "小架子", "models/shelf_B_small.glb", 1, 1),
        FurnitureDefinition("cabinet_small", "小柜", "models/cabinet_small.glb", 1, 1),
        FurnitureDefinition("lamp_standing", "落地灯", "models/lamp_standing.glb", 1, 1),
        FurnitureDefinition("cactus", "仙人掌", "models/cactus_medium_A.glb", 1, 1),
        FurnitureDefinition("rug", "地毯", "models/rug_rectangle_A.glb", 3, 2, FurnitureLayer.FLOOR_DECOR),
        FurnitureDefinition("picture", "挂画", "models/pictureframe_medium.glb", 1, 1, FurnitureLayer.WALL),
    )

    val byId = items.associateBy { it.itemId }

    fun initialRoom(roleId: String): HomeRoom {
        val placements = listOf(
            // 靠墙放床（back wall 在 z=0），占地 2×3，rotation=0 时宽是 x 方向
            PlacedFurniture("sample-bed", "bed_single", 1.5f, 1.5f, 0f),
            // 沙发对床放，占地 3×2，靠后墙
            PlacedFurniture("sample-couch", "couch", 4.5f, 6.5f, 180f),
            // 矮桌在右上角，和床、沙发都留出通道
            PlacedFurniture("sample-table", "table_low", 5.5f, 2f, 0f),
            // 地毯在中间（装饰层，不参与碰撞）
            PlacedFurniture("sample-rug", "rug", 4f, 4.2f, 0f),
            // 角落落地灯
            PlacedFurniture("sample-lamp", "lamp_standing", 7.5f, 7.5f, 0f),
            // 角落仙人掌
            PlacedFurniture("sample-cactus", "cactus", 0.8f, 7.3f, 0f),
            // 侧墙边柜
            PlacedFurniture("sample-cabinet", "cabinet_small", 0.5f, 4.5f, 0f),
            // 挂画在床头墙
            PlacedFurniture("sample-picture", "picture", 6f, 0.2f, 0f),
        )
        return HomeRoom(
            roleId = roleId,
            revision = 0,
            items = placements,
            character = HomeCharacter(x = 4f, y = 5f, rotation = 180f),
        )
    }
}
