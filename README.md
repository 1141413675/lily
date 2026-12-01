<p align="center">
  <img src="docs/images/hero.png" alt="Lily" width="100%">
</p>

<h3 align="center">本地优先的 AI 陪伴应用 · Android</h3>

<p align="center">
  <a href="https://github.com/1141413675/lily/actions"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/1141413675/lily/ci.yml?style=flat-square"></a>
  <img alt="Android 11+" src="https://img.shields.io/badge/Android-11%2B-83608C?style=flat-square">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1-83608C?style=flat-square">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-83608C?style=flat-square">
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-83608C?style=flat-square"></a>
</p>

<p align="center">
  聊天 · 语音通话 · 多角色 · 群聊 · 动态 · 记忆与关系
  <br>
  <a href="README.en.md">English</a>
</p>

---

Lily 是一款开源的 AI 陪伴 / 人机恋向 Android 应用。你可以养几个角色，和她们聊天、打电话、看她们发动态，让她们记住你说过的话，也记住你们走到了第几天。

> AI 陪伴像百合：好看，香，但有毒。太可控反而可怕，太迷人同样危险。Lily 想做的是那朵**贴着自己标签**的花。

角色、消息、记忆、通话记录都存在你自己的手机里。没有账号，没有云端同步，没有统计 SDK。

## 界面

| 角色主页 | 聊天信息 |
| --- | --- |
| ![角色主页](docs/images/role-profile.png) | ![聊天信息](docs/images/chat-settings.png) |

| 主题 · 亮 | 主题 · 暗 |
| --- | --- |
| ![亮色主题](docs/images/theme-light.png) | ![暗色主题](docs/images/theme-dark.png) |

## 核心能力

### 聊天与语音通话

- 文字、语音消息、图片、表情包、转发、点歌卡片，所有消息类型都可长按（回复、贴表情、转发、删除）。
- 语音按句流式合成，边生成边播；说错、说偏的表演指令与 Markdown 残留会在出声前拦掉。
- 轮次式语音通话：说完静音约一秒自动结束录音，识别、思考、播报各有可区分的状态动效；支持免提 / 听筒切换与回声抑制。
- 退到后台不断线：状态栏常驻通话胶囊，点一下回到通话页。

### 多角色与群聊

- 每个角色一套独立档案、人设、音色、对话、记忆与通话记录，可以同时存在多个。
- 群聊是一间房里的多方对话，落盘一屋一文件；未读按条计数，进房才清。

### 动态与生图

- 角色会自己发动态，也能配图；图片统一居中裁切，长图不撑高信息流。
- 点赞、评论、回复、转发（转发时从通讯录里挑人）。
- 动态、人设与关系的变化会回流到记忆里。

### 记忆、关系与做梦

- 记忆是 Basic Memory 格式的 Markdown 笔记，外加可选的本地向量检索；没有 embedding 时回落到中文关键词。
- 关系页记录相识天数、初识日期、相处方式；夜里「做梦」时整理白天留下的事。
- 删除的角色与对话进回收站，可以捡回来。

### 厂商整包接入

- 一次选服务方，对话、看图、联网搜索、读链接、语音、生图六项能力整套跟着换，不用逐项填地址与模型。
- 也支持逐项自定义：火山方舟（豆包）、OpenAI、Anthropic、Google Gemini、DeepSeek、月之暗面 Kimi、智谱 GLM、硅基流动、OpenRouter、Ollama / LM Studio 等。
- 密钥用 AndroidX Security Crypto 加密存在本机。

### 可选：让她动手

- 开启无障碍服务后，角色可以按技能（`SKILL.md` / `flow.yaml`）替你操作手机。
- 每一步动作都先过 Sentinel 策略层：密码框、受保护页面直接拒绝；支付、发送、删除一类操作先问你。
- 支持接入 MCP 服务（地图、出行等），配置见 [docs/mcp.md](docs/mcp.md)。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 语言 | Kotlin 2.1，JDK 17 |
| UI | Jetpack Compose + Material 3，自建设计 token（淡紫柔雾） |
| 异步 | Kotlin Coroutines / Flow |
| 网络 | OkHttp + kotlinx.serialization |
| 存储 | App 私有目录内的 JSON / Markdown；密钥走 AndroidX Security Crypto |
| 测试 | JUnit + Robolectric + Paparazzi，`core-*` 全部可在 JVM 上跑 |
| 最低版本 | Android 11（API 30） |

## 模块划分

```
lily/
├── app/            # Android 界面与功能装配：聊天、通话、动态、记忆、设置
├── core-api/       # 接口与数据结构，其他模块只依赖它
├── core-agent/     # 编排：聊天、提示词、工具、操作循环、安全确认
├── core-llm/       # 兼容 OpenAI / Anthropic 的模型客户端
├── core-memory/    # 记忆：Basic Memory Markdown + 检索
├── core-skills/    # 技能加载与校验（SKILL.md / flow.yaml）
├── core-sentinel/  # 安全策略：允许 / 询问 / 拒绝 + 审计
├── core-mcp/       # MCP 客户端
├── core-device/    # 设备侧能力抽象
├── core-health/    # 健康数据与记步
├── hands/          # Android 无障碍层：读屏、点击、输入
├── web-server/     # 网页版服务端
├── ios-hands/、ios-runner/  # iOS 设备接口与 Mac 端运行器
├── cli/            # 技能开发者命令行
├── skills/examples/ # 示例技能
├── docs/           # 架构、技能、语音、MCP 等文档
└── scripts/        # 构建脚本
```

```mermaid
flowchart LR
    UI["app<br/>Compose UI"] --> AG["core-agent<br/>编排 / 提示词 / 工具"]
    AG --> LLM["core-llm"]
    AG --> MEM["core-memory"]
    AG --> SK["core-skills"]
    AG --> MCP["core-mcp"]
    AG --> SEN["core-sentinel<br/>安全闸门"]
    SEN --> HANDS["hands<br/>无障碍执行"]
```

`core-*` 都是纯 Kotlin/JVM 模块，不依赖 Android API，可以在任何机器上跑单元测试。完整设计见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 构建与运行

需要 JDK 17 与 Android SDK 35。

```bash
# 首次先联网拉依赖，之后可以离线构建
scripts/gradle.sh --online test :app:assembleDebug
scripts/gradle.sh test :app:assembleDebug
```

`scripts/gradle.sh` 封装了 `./gradlew`，把构建产物放到仓库之外，保持工作区干净；也可以直接 `./gradlew`。GitHub Actions 会构建调试版 APK，产物在 Actions 里下载。

装好 APK 后：

1. 打开 Lily，进「我的 → 模型与接口」，填模型服务方的地址、模型名与 API Key（选厂商可以只填 Key）。
2. 回到「聊天」，新建或选中一个角色，开始说话。
3. 想要通话、生图、联网，就在同一个设置页里把语音与生图的服务方一并选好。
4. 需要手机操作能力时，按应用内提示开启无障碍服务。

## 隐私

- **数据在本地**：角色、消息、动态、记忆、通话记录都写在 App 私有目录；记忆是可直接阅读的 Markdown，路径为 `/sdcard/Android/data/dev.lily.app/files/memory/`，可以用 `adb` 拉走，也可以在「忘记」里删掉。
- **密钥不上传**：API Key 加密后存在本机，只在你发请求时附在请求头里。
- **没有后台**：本项目不带自建服务器、不带账号体系、不带统计与广告 SDK。除了你自己配置的模型与语音服务方，没有第三方会收到你的内容。
- **卸载即清空**：没有云端副本可以找回，重要记忆请自行备份。

## 上游与致谢

Lily 以开源项目「小满（Xiaoman）」为底座，保留其版权声明。无障碍驱动的手机操作、Sentinel 安全策略、Basic Memory 记忆格式、技能体系、MCP 接入、iOS 与网页端来自上游；多角色陪伴、语音通话、群聊、动态与生图、记忆与关系、界面重设计为 Lily 自研。

## 许可证

[MIT](LICENSE)。基于小满（Xiaoman）项目，沿用 MIT 许可证并保留上游版权声明。

<p align="center"><sub>AI 陪伴像百合：好看，香，但有毒。</sub></p>
