# 火山引擎管控面：真实调用验证记录

日期：2026-11-29
账号：`volc-2101643425`（账号级，非项目级）

## 怎么验的

用 `ve arkcli auth login` 走完 SSO，拿到账号级 profile；arkcli 的 STS 临时凭证
（`~/.arkcli/identities/<account>/sts.json`）里含 `ak` / `sk` / `session_token`，
正好是 V4 签名需要的三件套。

于是有两条独立的验证路径：

1. **Python 独立实现**直连管控面（与 App 里的 Kotlin 实现是同一套算法，两份代码）
2. **App 的 Kotlin 实现**用同一份凭证直连

两边结果一致 → 签名算法可信。

## 接口实测结论

### 1. 管控面接口形态

```
POST https://ark.cn-beijing.volcengineapi.com/?Action=<Action>&Version=2024-01-01
```

查询串固定两个参数，`Action` 在前。鉴权用 `Authorization` 头（V4 签名）。

### 2. `GetInferenceUsage` —— 官方用量

请求体：`{StartTime, EndTime, QueryInterval: "Day"|"Hour", Filters?, ProjectName?, ShowWindowDetail?}`
（前三个必填，日期为北京时间 `yyyy-MM-dd`）

响应结构（**外面包着 `Result`**）：

```json
{"ResponseMetadata": {...},
 "Result": {"Data": [[...]], "DataCount": 6,
            "Fields": [{"Name":"AccountID","Type":"BIGINT"}, ...]}}
```

`Data` 是**二维数组**，列含义由 `Fields` 定义。**必须按字段名取列，不能按下标**——
真实顺序是 `InputTokens` 在 [2]、`CacheTokensHit` 在 [3]、`OutputTokens` 在 [4]。

列：`AccountID / Day / InputTokens / CacheTokensHit / OutputTokens / ImageCount /
TotalTokens / ReqCnt / InputImageCount / AudioOriginalDurationMs`

### 3. `ListModelPrices` —— 官方价格

请求体：`{FoundationModelNames: [...], Dimensions: [{Name:"service_type", Values:["infer"]}]}`

响应：`Result.ModelPrices[].PriceGroups[].PriceItems[]`

**三个坑**（原来全踩了）：

| 坑 | 官方实际 | 原实现 |
|---|---|---|
| 模型名 | 只认**基础名** `doubao-seed-2-1-pro`，带版本号的 `doubao-seed-2-1-pro-260915` **查不到** | 直接传完整 id → 查不到 |
| 单位码 | **中文**「千tokens」「张」 | 按英文 `CNY_PER_THOUSAND_TOKEN` 判断 → 一条都解析不出来 |
| 缓存命中 | 有 `CacheHit` 价格项 | 完全没解析 |

`PriceItem` 字段：`Label` / `Price` / `PriceUnitCode` / `OriginalPrice`
（`Price` 是含折扣的实际价，`OriginalPrice` 是原价）

`Label` 的取值：`Prompt`（输入）、`Completion`（输出）、`CacheHit`（缓存命中）、
`AudioPrompt` / `AudioCacheHit`（语音）、`ToICompletion` / `ToILayerCompletion`（图片，按张）

单位换算（归一到「元 / 百万 tokens」）：

| 单位码 | 系数 |
|---|---|
| 「千tokens」 | ×1000 |
| 「百万tokens」 | ×1 |
| 「token」 | ×1000000 |
| 「张」 | 图片按张，原值 |

**单位码认不出来就放弃用在线价**——宁可退回内置快照，也不能显示差了几百倍的数字。

### 4. 缓存命中这件事很重要

真实账号近 7 天的官方用量：

| 日期 | 输入 | 其中缓存命中 | 输出 | 请求 |
|---|---|---|---|---|
| 11-28 | 192144 | 140480 | 820 | 49 |
| 11-27 | 24890 | 18712 | 114 | 7 |
| 11-26 | 44360 | 36400 | 495 | 12 |
| 11-25 | 137371 | 106640 | 467 | 36 |
| 11-24 | 328948 | 255904 | 1840 | 95 |
| 11-23 | 17884 | 6880 | 64 | 6 |
| **合计** | **745597** | **565016（75%）** | **3800** | **205** |

方舟的缓存命中价是普通输入的 **1/5**（2-1-pro：普通 ¥6/百万，缓存 ¥1.2/百万）。
不区分缓存就会把花费**高估约 67%**。

数据面（`chat/completions`）的 usage 里也有：

```json
"usage": {
  "prompt_tokens": 53, "completion_tokens": 834, "total_tokens": 887,
  "prompt_tokens_details": {"cached_tokens": 0},
  "completion_tokens_details": {"reasoning_tokens": 792}
}
```

所以本地记账现在会解析 `prompt_tokens_details.cached_tokens`，按缓存价计费。

## 签名

V4 签名与 AWS SigV4 同形：

```
CanonicalRequest = Method \n URI \n Query \n CanonicalHeaders \n SignedHeaders \n HexEncode(SHA256(payload))
StringToSign    = "HMAC-SHA256" \n RequestDate \n CredentialScope \n HexEncode(SHA256(CanonicalRequest))
kSigning        = HMAC(HMAC(HMAC(HMAC(SK, Date), Region), Service), "request")
Signature       = HexEncode(HMAC(kSigning, StringToSign))
```

**用 STS 临时凭证时，`X-Security-Token` 必须既加进请求头、又参与签名**——
只加头不签名，服务端算出的签名与请求头对不上，直接认证失败。

签名头：`host` / `x-content-sha256` / `x-date`（+ 有 token 时的 `x-security-token`），
按 ASCII 升序排列。

`Credential=<AK>/<yyyyMMdd>/cn-beijing/ark/request`

验证方式：一份独立的 Python 实现与 Kotlin 实现对同一份 body 产出**逐字符相同**的
`Authorization`（参考向量存在 `app/src/test/resources/volc_signature_reference.txt`，
用固定假凭证，任何人都能复现）。

## 回归测试

| 测试 | 作用 |
|---|---|
| `OfficialUsageParseTest` | 用真实响应样本解析用量（列顺序按名字取） |
| `OfficialPriceParseTest` | 用真实响应样本做单位换算；中文单位码；基础名推导 |
| `VolcControlPlaneLiveTest` | 真凭证直连（无凭证则跳过）+ 签名交叉验证 |
| `CacheAwareCostTest` | 缓存命中按缓存价算 |

`VolcControlPlaneLiveTest` 需要环境变量：

```bash
export VOLC_AK=...
export VOLC_SK=...
export VOLC_SESSION_TOKEN=...   # 用长期 AK/SK 时不用
```

## 两套凭证，别搞混

| | 用途 | 在哪创建 |
|---|---|---|
| 方舟 API Key（`ark-` 开头） | 数据面：调模型 | 方舟控制台 |
| IAM Access Key ID + Secret | 管控面：查价格与官方用量 | 火山引擎 IAM 控制台 |
| 豆包语音 Key（账号级） | 朗读 / 识别 / 通话 | 火山引擎 IAM 控制台 |

官方说明：方舟 API Key「仅用于调用方舟内模型或服务」。
