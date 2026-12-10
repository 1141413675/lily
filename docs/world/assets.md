# 世界素材许可审计

审计日期 2026-12-10。范围：工程里全部与 2D 世界有关的素材（`assets/home3d/` 按 spec 的 A5 冻结，不在范围内）。

## 一、已入库

| 包 | 文件 | 数量 | 作者 | 许可 | 入库位置 | 判定 |
|---|---|---|---|---|---|---|
| Isometric Buildings #1 | `b_*.png` | 129 | rubberduck | CC0 1.0 | `assets/town/iso2x/` | 许可通过，密度不符，备用 |
| Isometric Landscape | `t_*.png` | 128 | Kenney | CC0 1.0 | `assets/town/iso2x/` | 许可通过，纯地形，备用 |

两包共 257 张，1.9MB，均为原图整数 ×2，未改色。

来源页与离线包：

- https://opengameart.org/content/isometric-buildings-1 → `https://opengameart.org/sites/default/files/Isometric%20Buildings.zip`
- https://opengameart.org/content/isometric-landscape → `https://opengameart.org/sites/default/files/isometricLandscape.zip`

许可状态是打开页面逐个确认的，页面带 `license_images/cc0.png` 标记，不是靠印象。

## 二、审计不通过（已列入替换清单）

| 素材 | 文件 | 数量 | 作者 | 许可 | 问题 |
|---|---|---|---|---|---|
| LPC 人物图集 | `girl_idle/sit/walk.png`、`player_idle/sit/walk.png` | 6 | 未记录 | CC-BY-SA 3.0 / GPL 3.0 | 不是 CC0；没有逐文件作者与出处；闭源打包有传染风险 |

**替换方案**：按定稿规格自绘。帧 48×64、四方向、站立 2 + 行走 6 + 坐 2 + 睡 1 + 吃 2 + 洗 2，每方向 15 帧，先出 player 与 girl 两套共 120 帧；24 色调色板，换装只改衣物三层。自绘不用 LPC 的 64×64 帧格，避免图集结构上留有派生痕迹。

## 三、下载过但没入库的候选包

| 包 | 许可 | 不入库原因 |
|---|---|---|
| Isometric road tiles（`roadTiles_v2.zip`，Kenney） | CC0 | 只有地形，且与已入库的 Landscape 功能重复 |
| Isometric City（`isometricCity.zip`，Kenney） | CC0 | 32×32，精度只到 1~2px，缩到 32ppm 后糊 |
| Village Buildings（LightSkin） | CC0 | 64×64 侧视立面，与等距 45° 冲突 |
| isometric plant pack | **CC-BY 4.0**（不是 CC0） | 许可不符，且是 Blender 写实渲染，风格不搭 |

`isometric plant pack` 之前按 CC0 记过，这次逐页核对发现是 CC-BY 4.0，已改为不入库。

## 四、登记机制

- 清单文件：`app/src/main/assets/world/manifest.json`，每个包一条，写 `where`、`patterns`、`count`、`origin`、`license`、`author`、`url`。
- 规则文件：`app/src/main/assets/world/README.md`，规定新增素材必须先登记再入库。
- 强制校验：`app/src/test/kotlin/dev/lily/app/world/spec/AssetLicenseAuditTest.kt`，3 个用例，检查「`assets/world` 下无未登记素材」「声明数量与实际一致」「来源类别只有 cc0/hand/ai 且必备字段齐全」「替换清单的路径不得同时登记为可用」。

当前状态：没有来源记录的素材 0 个；来源不属于 CC0 / 自绘 / AI 修整三类的可用素材 0 个；`assets/world/` 下正式素材 0 个（阶段 0 的 Task 0.5 会先放 3 件 AI 家具）。