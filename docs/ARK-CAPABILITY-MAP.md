# 方舟能力 × Lily：用了什么、还没用什么

盘点日期：2026-11-29
依据：`ve arkcli` 的公开 API 目录（183 个）、账号可用模型清单（104 个）、以及 Lily 代码里实际的接口调用。

## 一句话结论

**Lily 用的是方舟的「模型能力」（聊天、生图、向量、语音、通话 + 管控面的价格与用量），
完全没用方舟的「平台能力」（托管 Agent、批量、微调、评测、视频、音频创作、内容安全）。**

前者是"调模型"，后者是"方舟帮你托管一整套 Agent"。Lily 自己实现了后者里的大部分概念
（记忆、梦境、会话、技能），只是用本地文件而非云端。

---

## 已经用上的

| 能力 | 方舟接口 | Lily 里的位置 |
|---|---|---|
| 聊天 / 多模态理解 | `POST /api/v3/chat/completions` | `OpenAiCompatibleClient` — 对话、操作模型（看截图） |
| 图像生成 | `POST /api/v3/images/generations` | `ImageGenerator` — 她主动发图 |
| 语义向量化 | `/api/v3/embeddings` | `MemoryEmbeddingSettings` — 记忆语义索引 |
| 语音合成 2.0 | `wss://openspeech.../api/v3/tts/bidirection` | `DoubaoTts` — 朗读 |
| 语音合成 3.0 | `https://voice.cn-beijing.volces.com/api/v3/text-to-speech/{voice_id}/...` | `DoubaoTts3` — 朗读（新一代） |
| 语音识别 | `wss://openspeech.../api/v3/sauc/bigmodel_async` | `DoubaoAsr` — 她听懂你说话 |
| 实时全双工语音 | `wss://openspeech.../api/v3/duplex/realtime/dialogue` | `RealtimeClient` — 通话 |
| 音色复刻 | `POST /api/v3/tts/voice_clone` | `DoubaoTts3.cloneVoice` — 用录音造音色 |
| 音色设计 | `POST /api/v3/tts/voice_design` | `DoubaoTts3.designVoice` — 用文字/图造音色 |
| 官方实时价格 | 管控面 `ListModelPrices` | 设置页「刷新官方价格」 |
| 官方账单口径用量 | 管控面 `GetInferenceUsage` | 设置页「用量与花费」官方那一栏 |

---

## 完全没用上的

### A. 内容创作类（方舟有模型，Lily 没接）

| 能力 | 模型 | 对 Lily 的意义 |
|---|---|---|
| **视频生成** | `doubao-seedance-2-5` / `-2-5-flash` / `-2-0-mini`（10 个） | 最大的想象空间：她能"发一段视频动态"，而不只是文字动态 |
| **音频创作** | `doubao-seed-audio-1-0` | 官方描述是「0 样本多模态音频创造」——**真正能"唱"的模型**。现在 Lily 的歌是 TTS 念歌词 |
| **播客生成** | `doubao-seed-podcast` | 长音频内容（她的"深夜电台"） |
| **3D 生成** | `doubao-seed3d-2-0` / `hitem3d-2-0` / `hyper3d-gen2` | 对陪伴场景价值低 |
| **数字人 / 虚拟人** | `content_generation · shadoweye` | 需要额外的形象系统，优先级低 |

### B. 平台能力类（方舟托管，Lily 自己实现了）

这一组最值得注意——**方舟的托管 Agent 平台和 Lily 的产品概念几乎一一对应**：

| 方舟 `managed-agents` | Lily 自己的对应物 | Lily 的实现方式 |
|---|---|---|
| `Memories_*`（增删改查、批量） | 记忆档案 `memory/relationship/profile.md` | 本地 Markdown + 本地向量索引 |
| `MemoryStores_*` | 语义索引 `PersistentVectorIndex` | 本地 |
| `Sessions_*` / `Sessions_threads_*` | 会话、群聊 `AgentSession` | 本地 |
| `Sessions_events_send` | 主动发消息（`ProactiveEngine`） | 本地 + 定时器 |
| `Dreams_*` | 梦境 `DreamEngine` | 本地定时任务 |
| `Environments_*` | 手机操作环境 | **本地无障碍**（比云端环境更贴近真实手机） |
| `GithubSkills_import` / `scan` | 技能 `skills/` 目录 | 本地目录 |
| `Credentials_*` | 密钥管理 | 本机加密存储 |
| `Sessions_tasks_*` | 提醒 / 定时任务 | 本地 `AlarmReminderScheduler` |

**这不是巧合**——说明"AI 陪伴"这套产品形态，方舟的托管平台已经做出来了。
Lily 的差异化不在"有没有这些功能"，而在**本地优先**（数据在自己手机、隐私好、不依赖云端费用）。

### C. 训练与质量类

| 能力 | 接口 | 说明 |
|---|---|---|
| **模型调优（微调/蒸馏）** | `customization-*`（9 个） | 用她的聊天记录微调一个专属模型。**但数据要上云**，和 Lily 的隐私主张冲突，得先想清楚 |
| **评测** | `evaluation-*`（8 个） | 批量评估她的回复质量，做人格一致性回归 |
| **批量推理** | `batch-*`（7 个） | 离线回放全部记忆做深度整理（比如"重写她的过往"），比在线聊天便宜得多 |
| **效果反馈** | `CasePlatformV1BadcaseReport` | 用户觉得她答得不好的，直接回流给方舟改进 |

### D. 运维与治理类

| 能力 | 接口 |
|---|---|
| 接入点管理（端点 = 一套模型组合 + 灰度） | `endpoints-*`（12 个） |
| 限流管理 | `usage-ListModelInferenceLimits` |
| 安全审计 | `audit-*`（3 个） |
| 内容安全 | `content-*`（16 个，含 3D/数字人/审核/视频） |
| 文件管理 | `files-*`（4 个） |
| Responses API（比 chat/completions 更适合 agent） | `responses-*`（4 个） |
| 多模态输入 | `multimodal-*` |
| Token 计数 | `tokenization-*` |

---

## 建议的下一步（按性价比排序）

1. **音频创作模型 `doubao-seed-audio-1-0`** —— 现在"唱歌"是 TTS 念歌词，
   有 0 样本音频创作模型才能真唱。改动小、感知强。
2. **视频生成 Seedance** —— 让"动态"不只是文字。这条会明显改变产品的形态，
   要先想清楚"她发视频"是不是想要的产品调性。
3. **批量推理** —— 拿来离线整理记忆，比在线对话便宜且不打扰用户。
4. **内容安全 `content-*`** —— 她发的图和说的话，现在没有云端审核兜底。

第 1 条最值得先做。3 和 4 是"该做但要排期"的。

---

## 技能包叫什么

装的是**火山引擎 Agent Toolkit**，一共六个技能，都在 `~/.agents/skills/`：

| 技能名 | 干什么 |
|---|---|
| **`volcengine-cli`** | 主技能。用 `ve` 命令操作火山引擎所有云资源（ECS、VPC、CLB…）与方舟 |
| `volcengine-knowledge-search` | 用 `ve docs search/fetch` 检索火山引擎官方文档全文 |
| `volcengine-billing-and-cost-management` | 查账单、费用、账户资金状态、资源包与代金券 |
| `volcengine-troubleshooting` | 各类错误的本地排查（OpenAPI、SDK、IAM、网络、存储、AI…） |
| `volcengine-find-skills` | 在技能市场里找更多技能 |
| `volcengine-feedback` | 给技能包提反馈、报告缺失能力 |

底层是两个可执行文件：

| 命令 | 版本 | 作用 |
|---|---|---|
| `ve` | 2.0.2 | 火山引擎 CLI 总入口，装在 `~/.local/bin` |
| `ve arkcli` | 1.0.49 | 方舟专用：183 个 API、模型清单、定价、用量 |

日常用法：

```bash
ve arkcli models list                              # 账号可用模型
ve arkcli api model.list_foundation_models --params '{"PageSize":20}'
ve arkcli api usage.get_inference_usage --params '{"StartTime":"2026-11-01","EndTime":"2026-11-28","QueryInterval":"Day"}'
ve docs search "豆包语音合成 3.0 复刻音色" --output text   # 查官方文档，免登录
ve arkcli auth status                              # 登录状态
```

在对话里直接说需求即可，我会自动加载对应技能——不用记命令。
