# 世界素材目录（assets/world）

这里放 2D 世界用的全部素材。目录按用途分：

```
world/
  manifest.json   许可清单，唯一登记处
  terrain/        地面、路面、水面、草皮
  props/          树、路灯、长椅、花坛等小件
  furniture/      室内家具
  chars/          人物帧
  ui/             世界界面用的图标和插图
```

## 登记规则

1. 任何文件放进本目录前，先在 `manifest.json` 里加一条，写清 `where`、`patterns`、数量、来源类别、许可、作者、链接。
2. 来源只能是三类：
   - `cc0`：公共领域素材。必须写 `title`、`author`、`url`、`file` 四项，四项缺一不入库。
   - `hand`：自绘。写一句用什么画的（例如「Pixelorama，24 色调色板」）。
   - `ai`：AI 生成后手工修整。必须写 `tool`、`date`、`retouch` 三项。
3. 风格按 `docs/world/pixel-spec.md`：32px/米、2:1、24 色、1px 线、左上光。降采样只许整数倍，放大只用 nearest。
4. 不合规的素材不要塞进本目录，写进 `manifest.json` 的 `replaced` 段，并写明由什么替换。
5. `AssetLicenseAuditTest` 会检查：本目录下每个素材文件都被登记、每个登记条目指向的文件数与声明一致、没有条目引用 `replaced` 里的路径。改完素材记得跑一次：

```
JAVA_HOME=<jdk17> scripts/gradle.sh :app:testDebugUnitTest --tests "*AssetLicenseAuditTest*"
```

## 当前状态

- 已登记：2 个 CC0 包（共 257 张，在 `town/iso2x/`，密度不符定稿规格，仅备用）。
- 待替换：`town/lpc/` 的 6 张 LPC 人物图集（非 CC0）。替换方案见 `manifest.json` 与 `docs/world/assets.md`。
- 本目录尚未放入正式素材，阶段 0 的 Task 0.5 会先放 3 件 AI 生成后修整的家具，阶段 1 起按 30~40 件的目录逐步补。