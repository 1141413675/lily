# 怎么创建 IAM 的 Access Key（给 Lily 查价格与用量用）

## 先搞清楚为什么需要它

火山引擎有**三套不同的凭证**，搞混了会一头雾水：

| 凭证 | 长什么样 | 能干什么 | 在 Lily 哪里填 |
|---|---|---|---|
| **方舟 API Key** | `ark-` 开头 | 调模型（聊天、发图、向量） | 「统一服务方 → 密钥」 |
| **IAM Access Key** | AK / SK 一对 | **管控面**：查官方价格、查官方账单口径用量 | 「火山引擎账号 → 访问密钥 ID / 访问密钥」 |
| **豆包语音 Key** | 账号级 | 朗读、识别、通话 | 「统一服务方 → 语音密钥」 |

官方原话：方舟 API Key「**仅用于调用方舟内模型或服务**」。所以填 `ark-` 那把
**查不了价格和用量**，必须是另一份。

---

## 方案 A：主账号 Access Key（最快，约 5 分钟）

适合：先跑通看看效果。

1. 登录 [火山引擎控制台](https://console.volcengine.com/)
2. 右上角头像 → **访问控制 IAM**
3. 左侧 **身份管理 → Access Key 管理**
   （直接链接：https://console.volcengine.com/iam/keymanage）
4. 点 **创建 Access Key**
5. **把 Secret 立刻抄下来**——只在创建时完整显示一次，关掉就再也看不到了
6. 填进 Lily：「我的 → 模型与接口 → 火山引擎账号 → 访问密钥 ID / 访问密钥」

⚠️ **主账号的 AK 拥有账号下所有资源的全部权限**，泄露等于把整个火山账号交出去。
官方文档明确写着「该密钥一旦泄露，可能造成信息安全风险与资源损失」。

---

## 方案 B：IAM 子账号 + 最小权限（推荐）

官方最佳实践原话：「推荐全面采用『子账号 + 最小权限原则』的访问控制策略」。

### 1. 建子账号

1. 主账号登录 [访问控制控制台](https://console.volcengine.com/iam/identitymanage/user)
2. **身份管理 → 用户 → 新建用户**
3. 填用户名（比如 `lily-readonly`）
4. **登录设置**：只勾 **编程访问**（用 Access Key 访问）
   - 系统会自动生成一对 AK/SK
   - **不要勾**「控制台访问」——用不上，还多一份密码要管
   - 官方建议人员用户与应用程序用户分离，别混用
5. 点「下一步」

### 2. 绑权限策略

在**权限设置**页面，搜索框里搜 `Ark`，选：

| 策略 | 说明 | 够不够 |
|---|---|---|
| **`ArkReadOnlyAccess`** | 全局只读，可查看所有资源配置，不能改 | ✅ **就用这个** |
| `ArkStandardGlobalAccess` | 除模型开通外的全部资源 | 权限偏大 |
| `ArkAgentDevAccess` | Agent 开发（建会话/记忆库/技能） | 权限偏大 |
| `ArkFullAccess` | 最高管理员，全部读写 | ❌ 权限太大 |

我们要调的 `ListModelPrices`（查价格）和 `GetInferenceUsage`（查用量）
**都是读接口**，`ArkReadOnlyAccess` 足够。

**作用范围**：选「全局」即可（只读操作，不涉及资源归属）。

> 绑定更高层策略后不需要重复绑定低层策略。`ArkAgentDevAccess` 在
> `ArkReadOnlyAccess` 与 `ArkStandardGlobalAccess` 之间。

### 3. 取 AK/SK

子账号创建后就能看到；也可以之后随时取：

**身份管理 → 用户 → 点子账号 → 管理 → 密钥页签**

两个注意：
- 每个 IAM 用户**最多创建 2 个** Access Key
- 密钥列表里可以**禁用**某个 Key（禁用即失效，可再启用）

### 4. 填进 Lily

「我的 → 模型与接口 → 火山引擎账号」
- 访问密钥 ID ← AccessKeyId
- 访问密钥 ← SecretAccessKey

Secret 只在本机加密保存（androidx security crypto），不上传。

---

## 填完之后

设置页上有两个按钮：

| 按钮 | 调什么 | 结果 |
|---|---|---|
| **刷新官方价格** | `ListModelPrices` | 模型清单里显示**你账号的实际价**（有折扣就是折扣价） |
| **查官方用量** | `GetInferenceUsage` | 整个账号的官方口径用量（含缓存命中） |

---

## 出问题时

| 现象 | 多半是 |
|---|---|
| 提示没填 Access Key | 两个框没填全 |
| `InvalidAccessKey` | AK 抄错了（位数不对） |
| `InvalidSecretToken` | SK 抄错了；或用了 STS 临时凭证且已过期 |
| `AccessDenied` / 无权限 | 策略没绑或绑错了；确认是 `ArkReadOnlyAccess` |
| 查得到但价格是空的 | 模型名要**基础名**（`doubao-seed-2-1-pro`），带版本号的 `doubao-seed-2-1-pro-260915` 查不到 |

---

## 安全清单

- ✅ 用子账号，不用主账号
- ✅ 只绑 `ArkReadOnlyAccess`
- ✅ 用完可以到控制台**禁用**这个 Key
- ❌ 不要把 AK/SK 提交进代码仓库
- ❌ 不要截图发到群里

Lily 里那把 Key 存在**本机加密的设置文件**里（`settings-secrets.xml`），
但仍建议用只读子账号——万一手机丢了，主账号 AK 的损失不可逆，只读的损失有限。
