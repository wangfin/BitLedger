# BitLedger MCP 批量账单导入设计

> 范围：一期设计 + 2026-11-17 至 12-04 的已发布/静态增量；**现行工具范围、读写门槛与回执边界见下节「现行功能与授权」**，下方第一至十节保留各期设计与历史证据。
> 状态（2026-12-04 文档整理）：2026-11-26 起新签只接受 `read`/`write` 两档（新 `write` 受 `MCP_WRITE_ENABLED` 总闸约束）；12/02 银行 PDF、12/03 微信对外转账本人确认与零钱通修复已发布；11/28 受限补录当日关停。发布 RID、pins 与未验项以[上线部署文档](上线部署文档.md)顶部和[开发功能记录](开发功能记录.md)为准。
> 2026-11-17 自主导入增量（后端 + H5 同发，最小健康通过）：后端 RID `20261117-autonomous-11a3a5a5-941dc76e-a1`、H5 RID `20261117-autonomous-h5-11a3a5a5-f592b1e7-a1`；`BILL_BATCH_ENABLED=true` 与新增 `BILL_BATCH_AUTONOMOUS_ENABLED=true` 已显式启用；**该次发布时**未创建生产高权限 Token、未真实入账，后续独立个案与未验边界见下节导航。
> 实现证据（2026-11-16）：真实 MySQL 8.0.29 独立 datadir/3317 + `bitledger_batch_it` 9 项集成测试通过；7 份真实样本离线解析通过（3886 行，三变体/两容器）；MCP SDK 15 项测试通过；H5 build 通过。以上均为隔离/本地层，不代表生产验收。
> **2026-11-16 一期冻结输入（当时）**：支付宝交易明细 GB18030 CSV、支付宝账单流水 GB18030 CSV、微信真实 XLSX（含 `.csv` 错误后缀）按魔数/内容识别；每批上限 2000 行、1 MiB、单文本 512 字符；**PDF 不纳入**。后续 2026-12-02 已另行发布银行 PDF 导入（浦发文本 PDF；扫描件待核），不回溯改写一期冻结范围，见下节「12/02–12/04 后续增量」。外部 AI 仅最小字段：行号/金额/时间/收支方向/脱敏摘要/平台与账户别名/授权分类钱包/原因；姓名、账号、交易号、完整备注、原文件、余额、历史明细不经新工具出站。
> 定位：本文是“外部 AI ＋ 批量 MCP 账单导入”（一期及后续增量）的**唯一设计权威**。README、功能规划、AI 功能方案、开发规范、上线部署文档只做状态说明与链接，不复制第二套接口契约。
> 基线：现有 11 个只读 MCP 工具及 `read` / `read_with_remark` 作用域**保持不变**（11/17 时点基线；2026-11-26 起新签两档，现行口径见顶部「现行功能与授权」），旧 Token 仍只具备原 11/2 工具能力；本设计增量对应的已证发布为 2026-11-17 自主导入后端 RID `20261117-autonomous-11a3a5a5-941dc76e-a1` + H5 RID `20261117-autonomous-h5-11a3a5a5-f592b1e7-a1`（上一版为 2026-11-17 H5-only 菜单补发 `20261117-mcpmenufix-h5-11a3a5a5-39e2fb20-a1` 与 2026-11-16 后端 `20261116-billbatch-11a3a5a5-eb619ea9-a1`）；后续 11/18 修复、11/19 ingress 与更晚发布见下节导航，并以[上线部署文档](上线部署文档.md)为准。
> 标记：**已确定** = 产品/架构方向已定；**推荐待确认** = 技术主线已给出，需用户确认；**未决** = 不得由实现方自行决定。
> **2026-11-17 增量（自主导入）**：已获批准并发布（后端 + H5 同发、一次后端重启、独立非 secret 写开关显式启用）；**该次未在生产创建高权限 Token、未真实入账**。范围、部署 pins、健康证据与未验层见第八节；一期“仅草稿 + 站内确认”的已发布历史不改写。
> **2026-11-18 局部修复**：`tools/list` 的 16 处具名 Long ID 声明由 `integer` 改为 `string | integer`（推荐字符串），授权名称 label/input 视觉分离；后端 + H5 已发布并完成最小健康，OpenCode 目录已重连刷新。服务端 `toLong` 精确解析、权限、事务与版本/分页字段未改。输入约定见 8.9。
> **2026-11-18 本地受限接入（该日期为本地实现/隔离验证时点，当时未发布；后端 ingress 已于 2026-11-19 发布并启用，见第九节）**：本地 OpenCode 插件 + 独立二进制上传 + `list_bill_batches` 已本地实现/隔离验证，三类例外已批准；截至 11/18 未部署、未开生产 ingress、未用真实文件/Token、未真实入账。发布事实见第九节。

---

## 现行功能与授权（2026-12-03 增补）

> 本节是**现行口径**，依据当前 `bitledger` 连接目录、2026-11-28 已发后端源码与 12/02–12/04 发布/静态记录核对；未调用生产 MCP、未查 Token 名单、未做真实账务验证。目录列出或 `tools/list` 可见**不等于**该 Token 有权调用，执行入口仍按 scope 复核。

### 新签发：只有 `read` / `write` 两档

- 创建接口只接受 `scope=read|write`，另加布尔 `includeRemark`；`includeRemark` 是同一档内的备注出站勾选，**不是第三档**。内部编码为 `read_v2` / `read_v2_remark` / `write` / `write_remark`。
- `write` 覆盖现代 `read` 的全部工具与查询能力，另加写入类能力；**只读需求优先选 `read`，确需写入时才选 `write`**，不默认建议日常开写档。`bitledger_read` 只是本机可选连接别名，不是服务端授权规则。
- 新 `read` 与旧 `read` 不同：新档多 3 个草稿只读工具（批次列表/预览/来源核对）；两者语义不要合并。
- 新 `write`（含 `write_remark`）受 `MCP_WRITE_ENABLED` 总闸约束，且**不含旧整批提交（`bill_import`/`commit_bill_batch`）与 `UNKNOWN_TYPE` 例外**；这些旧能力只按旧 Token 的原谓词兼容，不因新档自动获得。
- 2026-11-26 起旧多档 scope 停止新签，但既有 Token 仍按各自原谓词兼容；**本轮未撤销任何 Token、未下线旧能力**，是否仍有实际依赖需另行核查。

### 当前 `bitledger` 目录：20 项

`read` 与 `write` 均可用的 14 项：

| 用途 | 工具 |
| --- | --- |
| 账本与分类/标签 | `list_authorized_ledgers`、`list_categories`、`list_tags` |
| 账单查询 | `get_bill_page`、`get_bill_detail` |
| 钱包/预算/愿望 | `get_wallet_assets`、`get_budget_progress`、`get_wishlist_goals` |
| 统计 | `get_category_summary`、`get_income_expense_summary`、`get_trend` |
| 批次（只读） | `list_bill_batches`、`preview_bill_batch`、`reconcile_bill_batch_sources` |

仅 `write` 的 5 项：

| 用途 | 工具 |
| --- | --- |
| 草稿建议（仅保存分类/钱包建议，不入账） | `prepare_bill_batch` |
| 精确选集入账（普通收支） | `apply_bill_import` |
| 本地整理普通人民币收支直接提交 | `submit_structured_bills` |
| 回执查询（只读内容，但权限归 `write`） | `get_bill_import_receipt`、`get_structured_bill_receipt` |

第 20 项 `commit_bill_batch` 仍在目录中，但**仅旧 `bill_import` Token 可执行**，不能当作新档现用能力。

### 本机插件入口（非 `/api/mcp` 目录工具）

- `upload_bill_batch`：读取本机一个账单文件（支付宝 GB18030 CSV / 微信 XLSX / 浦发文本 PDF），以当前连接凭据上传建草稿，**不入账**；受服务端 ingress 开关约束（生产已于 2026-11-19 显式启用；本次未调用）。
- `apply_bill_batch`：owner 在 OpenCode 内对同一批次做一次精确选集确认，冻结 preview 的版本/摘要/ready 行/分类/钱包/金额后再调既有 MCP `apply_bill_import`；可选 `externalExpenseRows`/`confirmedWalletRows` 只选择已有行/分类/钱包，不改变金额、方向、时间或来源。
- `repair_bill_remarks`：仅限已批准清单与系统占位备注；受服务端开关与清单校验约束。
- 以上均为 `.opencode` 本地插件注册，不属于上面的 20 项服务端工具，也不因此获得额外 scope；插件可见不等于 Token 可执行。

### 当前没有的

- 没有通用手工记账、活动奖励入账工具。
- 11/28 的受限补录 `commit_approved_bill_entries` 当日关停，当前目录已无，不视为在线能力。

### 12/02–12/04 后续增量（现行补充）

- **2026-12-02 银行 PDF 账单导入（后端 + H5 已发布）**：浦发**文本型 PDF** 已可读，扫描件只生成待核对内容、**不可提交**；错轨与多钱包行仍待核；同额行有提示并按精确条件防并发重复。发布含一次授权迁移（`bill_batch_row` 三个可空列 + 唯一索引，无回填、无 DML）。真实 Desktop 点击、生产真实 PDF 与真实入账、真实 H5 交互未验。
- **2026-12-03 微信对外转账本人确认（后端 + H5 已发布）**：仅在成功、正额、支出、完整交易号、单渠道且无内部划转/退款/失败矛盾时，把“转账”置为 `EXTERNAL_PAYMENT_CONFIRM` **待核**，不自动 READY；本人明确选择具体行“记为对外支出”后才纳入，同轨多钱包须本人明确选钱包。新增可选 `externalExpenseRows`/`confirmedWalletRows`；旧调用不传时保持原严格规则，无新工具/表列/迁移/Token。
- **2026-12-03 微信零钱通渠道误判修复（仅后端已发布）**：仅支付方式完整值为“零钱通”时不再把该渠道本身当作内部划转；“转账”仍不自动 READY，明确对外付款仍待本人确认。type/status、用途、收款方及混合/退款/失败负例仍不可确认，钱包、来源与写入核心未改。
- **2026-12-04 PC 批次页面 H5 静态增量**：账单导入/核对、返回与批次续办为 H5 展现层发布，不改 MCP 工具目录、scope、服务端写入或回执；以[上线部署文档](上线部署文档.md)顶部为准。
- **主仓与已发候选的口径（2026-12-10 更新，2026-12-12 补记发布与推送事实）**：H5 与后端均已完成主仓回填——后端以 `20261206-placeholder-assets-114525d9-a1`（当前生产）源码树整树对齐，含 `read|write + includeRemark`、`apply_bill_import`/`get_bill_import_receipt`/`submit_structured_bills`/`get_structured_bill_receipt`、PDF 文本层解析、来源身份/渠道列与受限补录（默认关闭）；H5 `web/src/pages/security/mcp-token.vue` 与批量账单页按已发候选合并式回填。**主仓已与已发谱系同源**；回填代码已随 2026-12-12 统一窗口发布（后端 `20261212-unified-ea20a293-a1`，RID/pins 与健康见[上线部署文档](上线部署文档.md) §0），主仓已提交推送；授权迁移仍未执行（迁移本就不执行）。回填不改变已发范围，也不代表真实 Token/入账已验收。

### 回执与入口边界

- 站内 JWT 确认（版本/hash/ready 集合）、OpenCode 插件 `apply_bill_batch`（MCP 精确选集）、`submit_structured_bills`（结构化直提）是三条不同入口，回执字段、覆盖范围与幂等键不可互相假定；以各自实际回执和 [开发功能记录](开发功能记录.md) 为准。
- 本机插件可见、`tools/list` 可列、目录显示 20 项，都不等于某个 Token 有权执行；最终以服务端 scope/账本/开关复核为准。

> **历史区**：下方「历史发布记录索引」及第一至十节记录 11/16–12/03 的发布事实与各期契约，属历史/设计证据，不构成本节现行口径；其中的 scope 矩阵只描述当时签发的 Token。

## 历史发布记录索引（2026-11-16 – 12-03）

> 本节只做历史索引，不复制接口契约、配置或生产操作；逐次 RID、回执与未验项以[上线部署文档](上线部署文档.md)顶部和[开发功能记录](开发功能记录.md)为准。下列“已发布”均指当次最小健康，不等于业务/真机验收；现行工具与 scope 以顶部「现行功能与授权」为准。

| 时间 | 增量 | 状态 / 边界 |
| --- | --- | --- |
| 2026-11-16 | 一期：站内 CSV/XLSX 上传、两表草稿、`preview_bill_batch` / `prepare_bill_batch`、站内确认 | 已发布；该次未创建生产高权限 Token、未真实入账 |
| 2026-11-17 | 自主导入：多选账本 + `bill_import` + `commit_bill_batch` | 已发布；该次未创建生产高权限 Token、未真实入账 |
| 2026-11-18 | Long ID 声明 `string \| integer`、授权名称字段视觉修复 | 已发布；权限/事务未改 |
| 2026-11-19 | 后端受限 ingress + `list_bill_batches` | 已发布；真实生产 Token/上传全链未验 |
| 2026-11-20 | 受限来源只读核对 `reconcile_bill_batch_sources` + 微信日期修复 | 已发布；另含获批 5 笔实际入账个案，不证明全链 |
| 2026-11-21 | 私有备注列迁移 + remark-electric 后端 | 已发布；另含获批电费 1 笔入账个案；历史备注未回填 |
| 2026-11-22 | 精确选集快速入账 / 有据例外；授权页说明与三态 | 已发布；公共说明文字，schema/权限未改；旧支付宝 837 只读核对无入账 |
| 2026-11-23 | 专用历史备注修复入口（`bill_remark_repair` + apply 路径） | 已发布；仅入口，**0 回填**；真实 Token/回填/实机未验 |
| 2026-11-24 | 本地整理结构化直接入账：`bill_structured` + `submit_structured_bills` / `get_structured_bill_receipt` | 已发布（后端 + H5）；**0 账务/0 Token**；真实宿主加载与业务写入未验 |
| 2026-11-25 | MCP 统一 scope / 合并授权：`bill_structured_exception`（`bill_structured` 附加受开关约束的例外；旧 scope 不漂移） | 已发布（后端 + H5）；**0 账务/0 Token**；真实宿主/Token/业务未验；首轮误操作与纠正见上线部署文档 |
| 2026-11-28 | MCP 受限补录：`commit_approved_bill_entries` + 清单摘要绑定（三开关、默认全关） | 已上线并单笔 A1 实账后当日关停；**12 活动奖励未纳入且仍不可写**；发布/关停事实见上线部署文档 |
| 2026-12-02 | 银行 PDF 账单导入：浦发文本 PDF、扫描待核、同额防重 | 后端 + H5 已发布；一次授权迁移（三个可空列 + 唯一索引，无回填）；真实 PDF/入账/H5 交互未验 |
| 2026-12-03 | 微信对外转账本人确认 + 同轨多钱包明确选择 | 后端 + H5 已发布；仅 `EXTERNAL_PAYMENT_CONFIRM` 待核，旧调用默认严格；真实页面/业务写入未验 |
| 2026-12-03 | 微信零钱通渠道误判修复 | 仅后端已发布；不把“零钱通”本身当内部划转，“转账”仍不自动 READY；真实账号/写入未验 |

- 11/20、11/21 的实际入账是个案授权（见开发记录对应日期），不构成全部来源、链路或真机已验收。
- 旧 `read` / `read_with_remark` / `bill_draft` 权限与账本快照不因后续增量自动升级；此处为 11/25 前快照，不改变当时 scope 语义（现行两档见顶部）。
- 11/16–19 的历史状态仍按当次记录，不因后续发布倒写。
- 2026-11-24 结构化增量：新授权 `bill_structured` 对应「本地整理普通收支（可入账）」，owner 在授权页一次完成自开通，之后在同一 OpenCode MCP 连接内自行填写新签发的专用 Token 即可；不会把既有旧 Token 提权，原始账单文件不上送。若 OpenCode 2.4.1 的 `server/discover` 握手与服务端 MCP SDK 不兼容，经隔离验证可在客户端使用 `mcp.servers.bitledger.protocol="legacy"`；已能正常握手的用户无需改配置。本次仅发布入口与开关，未签发/使用真实 Token、未做生产账务或业务验收，详见[上线部署文档](上线部署文档.md)顶部。
- 2026-11-25 合并授权增量：新增 `bill_structured_exception`，语义为 `bill_structured` 能力 + 受 `BILL_BATCH_STRUCTURED_ENABLED` 约束的 UNKNOWN_TYPE 例外；创建时还要求 fast/exception/structured 三个开关与显式 riskConsent，旧 `bill_structured` Token 不自动获得例外，旧 `bill_apply_exception` 路径不变，`bill_import` 停止新签但旧 Token 执行兼容。无新 MCP 工具、无表/字段/API 迁移；本次未签发/使用真实 Token、未做真实 MCP 或账务写入，首轮误操作与纠正记录见[上线部署文档](上线部署文档.md)顶部。

## 一、结论摘要

一期做“**站内上传一次 CSV → 程序确定性解析 → 两张业务草稿表 → 外部 AI 只经两个 MCP 工具看疑难摘要/提交分类映射建议 → 本人在站内一次确认 → 既有业务层事务入账并返回稳定回执**”。

- 不建设站内 Agent、不新增站内模型调用、不引入 RAG/Graph/多 Agent。
- 用固定程序替代每次临时 Python/SQL 整理与多 Agent 编码复核；统计金额、来源守恒、重复判定全部由程序计算。
- 金融提交**不提供 MCP 工具**；外部 AI 只能提建议，确认动作只属于账本 owner 的 JWT 站内会话。
- 不保存上传原文件、不建通用 `fileRef`/文件存储平台、不新增本地 Node 适配器、客户端凭据或常驻工具。

---

## 二、已确定

1. **第一版路线**：外部 AI ＋ 批量 MCP，不建设站内 Agent/新模型调用。现有 AI 功能与 11 个只读 MCP 工具不因本设计改变（2026-11-16 时点口径；后续增量见现行区）。
2. **替代目标**：把目前每次导入账单时临时写 Python/SQL、人工分类映射、再靠多 Agent 编码复核的过程，收敛为项目内固定程序与固定工具。
3. **站内职责**：上传、查看、修订本人草稿、最终确认；站内不调用模型。
4. **外部 AI 职责**：只通过 MCP 读取完成判断所需的**疑难摘要**，提交分类/钱包映射等**建议**；不接触原文件，不直接入账。
5. **安全底线**：来源金额、时间、来源身份由程序解析且不可被模型改写；批次提交必须由 owner 在站内确认其当前看到的版本与 ready 集合。
6. **兼容底线**：旧 MCP Token、旧作用域行为不得回归；新能力独立默认关闭，发布与显式启用另需本任务明确批准。

---

## 三、推荐待确认架构

### 3.1 端到端流程

```text
用户 JWT 站内上传一种 CSV（单文件、单账本）
    ↓
后端内存读取字节 → 确定性解析/校验 → 规范化业务行
    ↓
写入 bill_batch / bill_batch_row 两张草稿表（不保存原文件）
    ↓
返回 batchId + 版本/hash + 行去向（ready / pending / 不导入）
    ↓
外部 AI（可选）→ preview_bill_batch 读取疑难摘要
    ↓
外部 AI（可选）→ prepare_bill_batch 提交分类/钱包映射建议
    ↓
服务端校验建议 → 版本递增 → 返回新预览（旧预览失效）
    ↓
owner 在站内复核当前版本/hash 与 ready 集合 → 一次确认
    ↓
既有 BillService 业务事务创建账单、更新钱包余额
    ↓
整批成功返回稳定回执；失败整批回滚，可安全重试
```

正常流程允许 `preview → prepare → 站内确认`；不为每笔账单反复调用工具。无法判定的行集中列为 `pending`，不逐条打断询问。

### 3.2 数据接入与解析

- **复用现状**：`BillImportExportController` 已有 `MultipartFile` 上传形态（`/bill/import/preview`、`/bill/import`），依赖中已有 Hutool 5.8.35 与 FastExcel 1.3。新入口复用这些能力，**不新增解析依赖**；具体 CSV 编码、表头、分隔符、引号与换行规则以用户提供的真实样例为准。
- **只先支持一种真实 CSV**：不默认支付宝、微信、所有银行或所有导出格式都支持；首期来源与格式未定（见“未决”）。
- **只处理现有人民币普通收入/支出**：外币、退款、内部划转、借还、语义不明等保留 `pending` 并给出原因；不猜语义、不自动换汇、不新增币种字段。
- **失败/取消等不入账行**：必须保留“不导入/待确认”去向与原因，便于对账；不得静默丢弃。
- **不自动创建钱包/分类**：映射不到既有对象时进入 `pending`，由 owner 在站内处理或改用建议。
- **原文件边界**：原文件留在用户本地；上传到项目自托管服务仅用于本次解析，不向第三方模型传原文件，也不让 MCP 读取 Windows 路径。这里限制的是“不把原文件交给外部模型/不让模型抄大 JSON/base64”，不是禁止上传到自有后端。

### 3.3 两张业务草稿表（已创建，迁移文件）

表名与字段已按 `sql/mysql/migration_mcp_bill_batch_20261116.sql` 实现；不建通用文件表、不扩公共 Schema。

| 表 | 作用 | 建议关键字段 |
| --- | --- | --- |
| `bill_batch` | 批次头、版本与提交回执 | `id`、`user_id`、`ledger_id`、来源类型/别名、`status`、`version`、`content_hash`、源行数/ready/pending/不导入计数、按收入/支出分列的程序核算金额、未知金额计数、创建/更新/过期时间、提交回执摘要、`bill_id` 关联摘要、逻辑删除 |
| `bill_batch_row` | 每行来源与处理结果 | `id`、`batch_id`、`user_id`、`ledger_id`、`row_no`、`source_ref`、来源身份字段（平台/来源账户/交易标识）、发生时间、方向、金额、脱敏描述、解析状态、建议分类/钱包、最终分类/钱包、去向（ready/pending/不导入）、原因码/原因、生成 `bill_id`、来源唯一键 |

约定：

- 草稿归属 `user_id + ledger_id`；所有读取/修订/确认按 owner 与绑定账本校验。
- 版本或内容摘要变化使旧预览失效；迟到建议不得覆盖 owner 已手工确认/修改的字段。
- 提交映射与稳定回执保留；不新增定时清理平台或任务系统。

### 3.4 站内 JWT 入口（已实现）

建议新增的能力仅为：上传并解析、查看批次/行、修订允许字段、确认提交、查看回执；全部走现有 JWT 受认证接口，只有本人可操作。

- 不复用 MCP Bearer 作为 JWT；不新增匿名提交路由；不改登录会话、凭据、密钥或现有认证契约。
- 上传入口直接接收字节并在内存解析，不引入 `fileRef` 注册/存储平台。
- 确认请求必须携带批次 `expectedVersion`/`content_hash` 与当前 ready 集合语义；服务端不接受“只有 batchId”的旧确认。

### 3.5 两个 MCP 工具（已实现，2026-11-16 已随生产开关启用）

工具已注册，受 `bill_draft` scope 控制；现有 11 个只读工具不变。生产已显式 `BILL_BATCH_ENABLED=true`，但真实 Token 下的工具调用尚未验收。

| 工具 | 输入 | 输出/边界 |
| --- | --- | --- |
| `preview_bill_batch` | `batchId`（可选分页/过滤） | 按 owner + 绑定账本 + 草稿权限读取批次；返回程序计算的数量/金额、必要合法分类/钱包元数据、疑难行脱敏摘要、版本/hash、已有稳定回执；不默认读整份历史账本、余额或完整备注 |
| `prepare_bill_batch` | `batchId`、`expectedVersion`、请求键、允许的分类/钱包映射建议 | 服务端逐项校验归属、合法值与版本；返回新预览与版本递增；来源金额/时间/来源身份不可改；旧预览失效 |

- **外部 AI 可见字段（已批准最小范围）**：仅行号、金额、发生时间、收支方向、脱敏后的类型/分类摘要、来源渠道/账户别名、候选分类/钱包元数据与原因码；完整备注、账号、原始文件、历史账单明细不出站。
- **正常路径**：一次预览 + 一次（或少量）建议提交即可完成大多数映射；`pending` 集中呈现，不按几十条逐笔停问。
- **规则加载**：分类/钱包/关键词匹配在单次请求内一次加载并在内存匹配；后端不再次调用 ChatModel 对同一行重复分类；统计金额由程序算，不由 LLM 生成。
- **可选后续分支（一期时未批准）**：一期**不把 `commit_bill_batch` 纳入**，也不允许用 `confirmed=true`、客户端工具批准或模型自称授权冒充服务端人工授权。2026-11-17 用户已另行批准“自主导入”增量并进入实现（见第八节），一期已发布的“仅草稿 + 站内确认”事实不变。

### 3.6 权限、确认与撤销

- **草稿权限**：草稿归 owner + ledger；MCP Token 新增受限 `bill_draft` 权限并绑定账本；不改成通用权限平台。
- **旧 Token 不升级**：`read` / `read_with_remark` 不自动获得草稿访问；旧 Token 行为不得回归。实现时必须检查新 scope 在现有只读 wrapper 与旧版本回退中的兼容性，不能只靠 `tools/list` 隐藏或模型自称已授权；不得假设旧 JAR 必然拒绝未知 scope。
- **旧 JAR 回退**：旧 JAR 的 `McpTokenServiceImpl.toAuthResult` 对 scope 无校验，回退后新 `bill_draft` Token 可能被当作 read。**回退旧 JAR 前必须先撤销所有含 `bill_draft` 的 Token**；不得声称旧包兼容已通过，不在本轮生产自动撤销 Token。- **站内确认唯一**：上传/查看/确认使用现有 JWT 认证；MCP Bearer 不是 JWT；不新增匿名提交，不改登录会话/凭据/密钥。
- **撤销语义**：撤销外部 Token 后，阻止该 Token 后续访问/修订，且不向其返回结果；不删除 owner 草稿，不剥夺本人 JWT 站内查看/确认权。无需把 Token 锁到金融事务，也不新增 Token 金融锁 Mapper。已准入的在途草稿操作可能完成，但撤销后不向其返回内容；请求键/修订版本保证重试不重复、不覆盖。
- **外部 AI 只提建议**：owner 站内所见版本/hash 与 ready 集合才是提交内容；服务端不以模型输出直接落账。
- **新能力独立关闭**：`bitledger.bill-batch.enabled`（ENV `BILL_BATCH_ENABLED`）默认 `false`，同时控制 JWT 批次接口与两个 MCP 草稿工具注册；关闭时旧 MCP/旧 Token 管理不受影响，不能靠 UI 隐藏作为安全边界。发布与显式启用需另获批准。

### 3.7 来源身份、去重与守恒

- **来源身份**：`owner + ledger + 平台 + 来源账户 + 交易标识`。真正提交时以来源唯一约束兜底；草稿中的重复行不得抢占已提交来源键。
- **禁止近似判重**：不以金额/时间相近判重复；不强改旧 Excel 指纹语义，不新增公共 Schema。
- **推导关系**：源行数 = ready + 明确不导入 + pending；金额按现有人民币与收入/支出分别程序核算，未知金额单列，不造“净额”。余额审计不等于来源守恒。
- **已删账单**：不自动释放来源去重身份；重新导入仍受来源身份约束。
- **历史边界**：不追溯旧账、不做全库快照。既有历史账单、旧导入、备份恢复缺少来源元数据时不能反推来源，也不宣称已覆盖跨恢复后的精确去重；不改既有 9 类备份“空账本”判定。新草稿/回执与既有备份的兼容性列为实施验证项，**不把新增表自动写成已纳入现行备份**。

### 3.8 提交、幂等与事务

- 站内提交只锁本批次，核对 `expectedVersion`/hash、当前 ready 集合、关联分类/钱包/账本与来源唯一约束；复用 `BillService` 创建账单与钱包原子更新。
- 任一失败整批回滚；不裸 SQL 批量插账。
- 同一提交重试返回同一稳定回执，不再改余额；请求键/版本保证不重复入账。
- 关联对象失效或新并发来源冲突会使原预览过期：拒绝旧确认并提示刷新，不静默改集合。
- 存在 `pending` 时不能称“整份都已入库”；只能说明 ready 部分已提交及剩余去向。

### 3.9 起始限额与过期（已批准）

- 起始上限：**2000 行/批、1 MiB 规范化业务数据、单文本 512 字符**（2026-11-16 已按真实样本批准，替代 500 行起始值）。超限明确拒绝，不静默截断。
- 草稿建议 **7 天过期**：过期后“不可继续使用”，不承诺后台物理删除；已提交映射与回执保留。
- 已按真实样本确认三表头两容器：支付宝交易明细 12 有效列、支付宝账单流水 16 有效列、微信 XLSX 11 列；来源账户无可靠逐行本方 ID，必须由 owner 在站内显式选择/填写来源账户别名（不是钱包，不把对方账号当本方）。

---

## 四、已批准输入与仍需验证的门禁

用户已于 2026-11-16 一次集中确认：

1. **首期来源/CSV 格式**：支付宝交易明细 GB18030 CSV、支付宝账单流水 GB18030 CSV、微信真实 XLSX（含 `.csv` 错误后缀）按魔数/内容识别；PDF 不纳入（此为 2026-11-16 首期范围；12/02 已另行发布银行 PDF 导入）。
2. **推荐主线**：两个 MCP 草稿工具 + 站内确认、两张草稿表、独立 JAR/H5 候选、发布时后端短暂重启、默认关闭后的显式启用，均已批准。
3. **外部 AI 可见字段**：采用最小范围（行号/金额/时间/收支方向/脱敏摘要/平台与账户别名/授权分类钱包/原因）；姓名、账号、交易号、完整备注、原文件、余额、历史明细不出站。
4. **写边界**：实现、隔离测试、候选准备已获准；生产访问/发布/启用不在实现阶段自动执行，需调度器接续审查后另行发布。

仍需由实现/验证证据回答（不是重新问方向）：
- 2000 行/批、1 MiB、512 字符上限与 XLSX 解压/行数边界是否实际拒绝而非截断。
- 旧 Token 与新受限草稿 scope 的兼容守卫、撤销后出站、跨 owner/ledger 隔离。
- 两表与既有 9 类备份/恢复的兼容性；不能纳入时如实标边界。
- 真实 MySQL 下的来源唯一约束、整批回滚、余额原子、同批/跨批并发与稳定回执。

**方向不再重复询问**；以下仅作为实现验收门禁。

---

## 五、实施阶段与验收（不含日期/人日承诺）

| 阶段 | 内容 | 通过条件（最小） |
| --- | --- | --- |
| P0 输入确认 | 锁定一种真实 CSV 与脱敏样例、字段可见性、写边界 | 用户确认第四节 |
| P1 草稿与站内链路 | 幂等迁移两表、内存解析、上传/查看/修订/确认接口、既有业务事务入账 | 单测覆盖解析/权限/精度/事务/幂等；隔离 MySQL 实测 |
| P2 MCP 两工具 | 受限 scope、`preview`/`prepare`、旧 Token 兼容与撤销语义 | 旧 Token 不回归；跨 owner/ledger 拒绝；迟到建议/版本失效 |
| P3 H5 | 上传、疑难行复核、一次确认、回执与去向展示 | 构建通过；不引入新依赖/主题破坏 |
| P4 候选与发布 | 独立候选、专用幂等迁移、JAR+H5、短暂重启、显式启用 | 明确授权；所有权证明/严格 TLS/OpenAPI 404/权限拒绝全停 |

验收要点：来源精度与编码（引号、换行、BOM）、CSV 行守恒、金额分方向核算、同源并发、失败回滚、重试同回执、撤销后不出站、`pending` 不被宣称入库。

测试环境沿用现有 JUnit/Mockito/Node 与已安装 MySQL 8.0.29 独立 datadir/3317；不装新平台，不触碰原 3306、Docker Redis 阻塞项或正式账务。Docker 因 BIOS SVM 关闭无 Redis，不让其阻塞不依赖 Redis 的新功能测试；未变的普通 Cookie/Redis 恢复、WebAuthn 真机继续分层标“未验”，不以 Mock 代替真实 Redis。

必须覆盖的隔离测试：权限与旧 Token 拒绝、跨 owner/ledger、CSV 精度/编码/引号/换行、版本/迟到建议、同源并发、余额更新、失败整批回滚。涉及真实 DB、权限、公共接口或并发语义的实际 diff，由只读 Reviewer 聚焦审查；原范围自动返修一次，普通 fixture 修错不重复请批。没有源码 diff 时不在文档阶段启动 Reviewer。

发布约束：候选只从已发 backend 源码胶囊与 11/15 冻结 H5 来源构造，只移植本期改动；新增两表用专门幂等迁移，禁止整本含 DROP 的初始化 SQL 上生产；不改现有 secret/认证/既有账务、不触 Hub。默认无自动回退授权；回退需新批准并保留新表/回执/已写账单，禁止 DB 覆盖回滚或清 Redis。最小部署健康不等于生产真实账单写入验收。

---

## 六、当前明确不做

- 不建设站内 Agent、站内模型调用、RAG、Graph、多 Agent 编排或新模型供应商接入。
- 不新增通用文件存储/`fileRef` 平台、本地 Node 适配器、外部客户端凭据或常驻工具。
- 不提供 MCP 金融提交工具，不允许模型直接落账、改来源字段或替代 owner 确认。
- 不自动抓取支付宝/微信/银行、不自动换汇、不自动新建钱包/分类、不追溯旧账。
- 不新增微服务、MQ、任务平台、公共 Schema 或新测试框架。

---

## 七、文档状态影响

- 本文件已更新为“2026-11-16 已发布（最小健康）”；生产两表已创建、`BILL_BATCH_ENABLED=true` 已启用、后端 JAR 与 H5 已切换，真实账单写入与生产 Token 调用仍未开始。
- 其余文档的“已发布”标记指向本文；只有本文与[上线部署文档](上线部署文档.md)都有真实证据时才改发布状态。
- 现有只读 MCP 工具、只读 Token 作用域、当前认证与发布事实不因本设计改变。

---

## 八、自主导入增量（2026-11-17 已批准并发布；最小健康通过，真实 Token/入账未验）

### 8.1 定位与授权范围

在既有“上传 → 草稿 → 外部 AI 建议 → 本人站内确认”之上，新增**本人显式委托的自主导入**能力：一个高权限 Token 可读取普通账务、读取/提交草稿，并**自主提交**本人所选授权账本内的合格 ready 草稿，无需逐批站内确认。

用户已明确批准：

1. 授权账本支持**多选**及“全选当前账本”；选择为**创建时快照**，未来新建账本不自动纳入。不排查/修改既有 ledger 查询权限。
2. 新作用域 `bill_import`：可用 11 个普通只读工具（不含完整备注）、既有 `preview_bill_batch` / `prepare_bill_batch` 与新增 `commit_bill_batch`；AI 可自主提交，不再逐批站内确认。
3. **明确允许已有草稿**：可提交所选账本内**已有及后续**未过期、version/hash 匹配的合格 ready 草稿；**不设 Token 创建时间截断**。创建授权时必须在本人 JWT 界面明示“包括已存在草稿、会更新余额、无需逐批确认”，默认不选高权限，用户显式勾选风险同意后才可创建。
4. 旧 Token 一律不升级、不扩账本；不后台扫描/自动提交旧草稿。创建授权是委托能力，不代表本轮处理旧 G 盘账单。

### 8.2 作用域与工具矩阵（服务端执行校验，不只隐藏 `tools/list`）

| 能力 | `read` | `read_with_remark` | `bill_draft` | `bill_import` |
| --- | --- | --- | --- | --- |
| 11 个普通只读工具 | 是 | 是 | 否 | 是 |
| 完整备注/关键词检索 | 否 | 是 | 否 | **否**（不隐含备注） |
| `preview_bill_batch` / `prepare_bill_batch` | 否 | 否 | 是 | 是 |
| `commit_bill_batch` | 否 | 否 | 否 | 是 |

- 谓词沿用现有字段与框架：普通只读 = 旧 `read`/`read_with_remark` **或** `bill_import`；草稿 = 原 `bill_draft` **或** `bill_import`；金融提交 = **仅** `bill_import`。不新增 scope 数组/权限平台/状态机。
- 独立开关启用时 MCP Server 注册最多 **14** 个工具（11 只读 + 2 草稿 + `commit_bill_batch`），但注册/`tools/list` 可见不等于任何旧 Token 可调用：旧 `read`/`read_with_remark` 仍只具备原 11 个只读能力，`bill_draft` 仍只具备 2 个草稿工具且不能提交，只有 `bill_import` 可调用 14 个。所有执行入口服务端复核 scope。
- `bill_import` 仍不输出完整备注、账号、交易号、原文件、余额明细或历史来源字段；批次输出保持既有脱敏摘要。

### 8.3 独立金融开关（默认关闭）

- 新增非 secret 开关 `bitledger.bill-batch.autonomous-enabled`（ENV `BILL_BATCH_AUTONOMOUS_ENABLED`），默认 `false`。
- **同时**控制：`commit_bill_batch` 注册、金融写执行服务准入、`bill_import` Token 创建。
- 既有 `bitledger.bill-batch.enabled=true` **不等于**开启金融 MCP；原 JWT 人工确认不依赖该开关，旧 `read`/`bill_draft` 行为不变。
- `/bill/batch/capability` 仅小幅增加只读标志 `autonomousEnabled`（取值为 `enabled && autonomous-enabled`），供前端隐藏高权限选项；失败按关闭处理，不作为安全边界。不改 `auth/me`、登录契约或全局 OpenCode MCP 配置。

### 8.4 Token 创建与展示

- 只走本人既有 JWT 接口 `POST /user/mcp-token/create`；新增可选 `riskConsent` 字段，仅 `bill_import` 必需为 `true`（旧入参兼容）。
- `bill_import` 创建条件：MCP 已启用 + `bill-batch.enabled` + `autonomous-enabled` + 显式 `riskConsent=true` + 所选账本逐一归属本人；缺一拒绝。
- 账本以**字符串编号快照**提交，不做 `Number()` 转换，避免 Snowflake Long 精度丢失；不用动态 `all=true` 通配。
- 列表用既有 `expiresTime`/`ledgerIds` 展示绑定账本名称/数量与到期状态；过期 Token 不再只显示“启用”。不新增永久 Token、刷新机制或权限管理平台。

### 8.5 金融提交复用与准入顺序

`commit_bill_batch` 输入仅 `batchId`、`expectedVersion`、`contentHash`；`ledger`、owner 与来源字段从真实批次核验，不接受模型自称。

新增 MCP 金融写外层事务服务（独立 Bean，真实代理生效），固定顺序：

1. 独立开关校验；
2. **Token 行锁** + 全量复核（存在/未撤销/未过期/账号启用/scope/账本可解析）；
3. **批次行锁** + 真实 owner/账本校验；
4. 批次锁后再次复核 Token（固定 Token→batch 顺序）；
5. 以 Token 的 owner 身份复用既有 `BillBatchService.confirm`：ready 集合、版本/hash、过期、来源唯一约束、`BillService` 账单事务与钱包原子更新、已提交重试同回执。

不裸 INSERT、不改来源金额/时间/身份语义、不新建钱包/分类、不删除或修改旧账。退款/划转/借还/理财/充值提现/红包/外币/不计收支等 pending 保持 pending，不会被提升。上传仍只在站内 JWT 入口，MCP 不提供上传/抓文件。

### 8.6 撤销线性边界与失败语义

- **撤销先完成**：撤销 UPDATE 已提交后，新提交在 Token 复核处拒绝，不进入金融事务。
- **提交已准入**：事务持 Token 行锁，撤销 UPDATE 只能等待；已提交事务不被追溯取消，撤销随后生效。不造状态机/新表；普通 JWT confirm 与普通草稿不为此全绑定 Token 锁。
- 准入前/业务校验失败返回业务错误并整批回滚（未入账）；准入后非业务异常或出站前复核发现 Token 撤销，必须返回“**提交结果不确定：可能已执行，请站内查看批次回执，勿新建批次重复提交**”，不回显回执内容，**绝不声称未入账**。
- 断线重试同一 `batchId` 返回同一稳定回执，不重复更新余额。

### 8.7 发布与回退约束（2026-11-17 已执行）

- 已在只读 Reviewer 通过后，按批准范围发布新 JAR/H5、追加非 secret `BILL_BATCH_AUTONOMOUS_ENABLED=true`、`bitledger.service` 短暂重启 1 次并显式启用；**未创建生产高权限 Token、未真实入账**。
- 生产回退无自动授权；回退须保留账务与回执。旧 JAR 对未知 scope 无校验，回退前**必须先撤销所有含 `bill_import` 的 Token**。
- 新 RID 专属受保护 receipt/marker/inventory 已分别写入 `/var/lib/bitledger/release-meta/20261117-autonomous-11a3a5a5-941dc76e-a1/` 与 `/var/www/ledger/.release-meta/20261117-autonomous-h5-11a3a5a5-f592b1e7-a1/`；未覆盖 2026-11-16 与 2026-11-17 菜单补发的历史 receipt。

### 8.8 验证证据（本地/隔离 + 生产最小健康）

- 单元：`McpTokenServiceImplTest`（含 import 开关/风险同意/行锁复核）、`McpBillCommitServiceTest`（准入顺序/跨 owner/未授权账本/二次复核/异常语义）。
- 真实 MySQL 8.0.29 独立 datadir/3317（`bitledger_batch_it`）：`McpBillCommitMysqlIT` 6 项，覆盖创建前已有草稿提交、撤销先完成、撤销等待已准入事务、版本/hash 失配、跨 owner/未授权账本、同批重试同回执、整批回滚与余额原子。
- 真实 HTTP 端到端：`McpBillCommitHttpIT` 3 项，JWT 创建 `bill_import` Token → 真实 MCP Java SDK 调用 → 真实批次/余额/稳定回执；read Token 不能提交；缺风险同意/他人账本不能创建。
- MCP SDK 协议层：`McpServerSdkCompatibilityTest` 19 项，含 read/draft 不能 commit、import 可只读/草稿/提交但备注不出站、开关关闭不注册且执行拒绝、撤销后不回显回执。
- H5：`mcp-token-multiselect.test.mjs` 5 项 + 既有 `mcp-menu-regression.test.mjs` 2 项；多选/全选当前/ID 不丢精度/风险同意/低权限不误发/到期可见。
- **生产发布（2026-11-17，最小健康）**：后端 RID `20261117-autonomous-11a3a5a5-941dc76e-a1`（JAR 94,821,228 B / `941dc76e…`）、H5 RID `20261117-autonomous-h5-11a3a5a5-f592b1e7-a1`（ZIP 4,103,479 B / `f592b1e7…`，99 entries；index 3,609,944 B / `8bb0fba7…`；union 274 文件 / 12,192,394 B）；仅追加 `BILL_BATCH_AUTONOMOUS_ENABLED=true`（root:bitledger 640，1147→1182 B，保留 `BILL_BATCH_ENABLED=true`），`bitledger.service` 重启 1 次（PID 980657 → 995806，NRestarts=0），`sw.js`/`manifest` 未变；严格 TLS 无 `-k`：根 200/bytes/hash 匹配、entry 200、直接 CSS 200、mine chunk 含 `MCP 授权`、MCP 页 chunk 含 `bill_import`/`riskConsent`/全选/自主导入、旧 entry/mine 兼容 200、匿名 `/api/auth/me` 401、`/api/v3/api-docs` 404、MCP 无 Bearer 401。**No DDL / 未执行 SQL / 未创建生产 Token / 未真实入账**。
- **真实 H5 浏览器（主会话，隔离合成账号）**：真实密码 UI 登录 → “我的” → MCP 授权菜单成功；3 个合成账本 A/B/C；初始 0/3 且默认 `bill_draft`、risk=false；pointer 选 A+C→2/3、全选→3/3、清空→0/3、再全选 3/3；真实打开权限 picker 选“自主导入（读取＋草稿＋入账）”，显示已有及后续/余额/无逐批确认文案，未同意时点创建被拒且无 token-box、未创建 Token；console 仅 2 条既有 symbol path 截断警告。未做 375px/真机/PWA/生产真实登录。
- **仍未验**：生产真实高权限 Token 的认证态 MCP initialize/list/call 与 14 工具可见性、跨账本拒绝、生产真实批次 commit/钱包余额/稳定回执、生产 Redis 会话路径、真机/PWA。测试中的事务/SDK/HTTP 证据均属隔离层，不冒充生产金融验收。

### 8.9 具名 ID 输入与 schema 约定（2026-11-18 局部修复）

- `tools/list` 中 16 处具名 Long ID（`ledgerId`/`billId`/`batchId` 及 mapping 的 `categoryId`/`walletId`）声明为 `type: ["string","integer"]`，描述明确“推荐十进制字符串；超过 2^53-1 必须传字符串”。
- 服务端 `toLong` 原本已按十进制字符串精确解析；本次只改 schema 声明，**未改 parser/权限/`run`/`runWrite`/事务**；`pageNo`/`pageSize`/`expectedVersion` 等分页与版本字段仍为 integer。
- 客户端应优先传字符串 ID；JSON number 仅在 ≤ 2^53-1 时安全。该约定同时适用于自主导入的 `commit_bill_batch`（`batchId` 可为 string）。
- 发布：backend `20261118-mcp-longid-11a3a5a5-95b60cf5-a1`（JAR 94,821,413 / `95b60cf5…`）+ H5 `20261118-mcp-namefield-h5-11a3a5a5-30d42030-a1`（index `6b24bd9b…`，319 文件）；一次重启，env/config/unit hash 不变，No DDL/未执行 SQL/未创建 Token/未真实入账；OpenCode 目录已在 `H:\Java_demo_new\BitLedger` 重连刷新。主会话 3 个只读聚合调用待主会话只读复测。

---

## 九、本地受限接入增量（2026-11-18 本地实现/隔离验证；2026-11-19 后端 ingress 已发布）

> 状态：**后端冻结 JAR 已于 2026-11-19 发布并启用 `BILL_BATCH_INGRESS_ENABLED=true`，H5 保持 11/18 不变；真实生产 Token/账单上传→list/preview/prepare/commit 全链、真实入账仍未验**。未新增常驻服务、未使用真实账单/Token、未新增生产 Token、未真实入账。历史 11/16、11/17、11/18 已发布事实不倒写。

### 9.1 已批准边界

用户已明确批准三项例外：① OpenCode 本地受限插件（不另启常驻服务）；② 插件仅在封闭内存复用当前 `bitledger` 连接凭据，不另存/不输出 Token；③ 既有 `bill_import` 新增“上传建草稿 + 批次发现”，`read`/`read_with_remark`/`bill_draft` 不升级、原账本快照不扩。上传只建草稿，不入账。

链路：**本地受限工具读取允许文件 → HTTPS 直传 ledger.webswb.cn → 后端创建草稿 → MCP `list_bill_batches` 发现 → `preview`/`prepare`/既有 `commit`**。原 JWT 上传/确认入口、登录契约、MCP `/mcp` 端点与旧 scope 行为不变。

### 9.2 后端独立入口

- 新增 `BillBatchUploadServlet`，精确路径 `/mcp/bill-batch/upload`（公网经既有 Nginx `/api` 反代为 `/api/mcp/bill-batch/upload`）；独立 `McpAuthFilter` 实例 + 精确 Servlet 注册，不把原 Filter 变全局。
- 只接受 `bill_import` scope；复用 MCP Token 校验/限流/owner + 授权账本/UserEnabled/过期撤销/`McpRequestContext`，执行线程 `LoginUserContext` finally 清理。
- 原始字节 body（非 multipart、不落临时盘），1MiB 硬上限；`Content-Length` 已知先拒绝，未知也按读取上限截断拒绝；归属/权限在读 body 前拒绝。
- 上传前后两次复核 Token；撤销/未知网络返回 `status=unknown` + `requestKey`，不回显 batchId，不冒称未建批；同 `requestKey` 由既有唯一约束/幂等恢复。
- 成功只返回 batchId（字符串）/version/contentHash/计数/过期时间；不含原文件、来源行、交易号、账号、完整备注、金额或服务器路径。
- `X-Bill-Filename` 按 UTF-8 URL 编码传输（HTTP header 仅 ASCII）；Servlet 解码后仅用于既有上传入参，文件名不落库、不改领域对象；非法百分号编码回退原值，不因该头 500。
- 新增独立非 secret 开关 `bitledger.bill-batch.ingress-enabled`（ENV `BILL_BATCH_INGRESS_ENABLED`，默认 false），控制上传 Servlet 与 `list_bill_batches` 注册；不改既有 `BILL_BATCH_ENABLED`/`BILL_BATCH_AUTONOMOUS_ENABLED` 或生产 env。
- 2026-11-19 生产：后端 RID `20261119-mcp-ingress-11a3a5a5-84b0d3da-a1`（JAR 94,833,625 / `84b0d3da…`）已发布；env 仅追加 `BILL_BATCH_INGRESS_ENABLED=true`（1182→1214 B / `a70eae25…`），一次短重启 exit 0；H5/application-prod/unit 未变。

### 9.3 `list_bill_batches`（仅 bill_import）

- 输入：`ledgerId`（必填，字符串推荐）、`pageNo`（默认 1）、`pageSize`（1~100，默认 20）、`status`（可选 0/1）。
- 服务端按 owner + ledger 分页查询批次头；先校验 Token 授权账本，不接受模型传 owner；只返回 batchId（字符串）/ledgerId（字符串）/sourceType/alias/status/version/contentHash/行去向计数/时间；不返回来源行/交易号/账号/完整备注/金额，不全表查后过滤。
- 旧 `read`/`read_with_remark`/`bill_draft` 调用一律 scope 拒绝；工具注册隐藏不是安全边界，执行入口再次校验。

### 9.4 本地插件

- `.opencode/plugins/bitledger-bill-import/index.ts` + `core.mjs`（纯逻辑）；OpenCode V2 原生 server plugin，不新增常驻进程/本地 MCP server/Node 适配器。
- 工具 `upload_bill_batch`：`localFilePath`（绝对/项目内相对）、`ledgerId`（字符串）、`sourceAccountAlias`（owner 明确别名，不是钱包）、可选 `requestKey`；无 Token 参数、无任意 uploadURL。
- `ctx.permission.assert` 精确 read / external_directory / 固定 `https://ledger.webswb.cn` 的 webfetch；deny/reject 原样传播；透传 `context.signal`；文件 ≤1MiB，不落盘、不 base64、不向模型传内容。
- `ctx.mcp.transform` 只读 `editor.get('bitledger')` 的当前快照；仅接受同源 https 连接；支持 literal / `{env:NAME}` Authorization，在宿主内存解引用；缺失/其它 auth 形态 fail-closed；不 update/set/remove、不读配置/凭据存储、不输出 header。
- 快照捕获由 `captureConnection` 统一：`disabled=true`、非 remote、无 Authorization 一律 null；headers 只保留 Authorization，不复制无关头，因此禁用后的 transform 重放不会保留可上传凭据（B1）。
- 出网前文件名按 `encodeURIComponent` 转 ASCII，避免 Fetch Headers 的 ByteString 在中文文件名上构造失败；文件名长度在插件侧仍受 255 字符限制（B2）。
- 服务端 5xx 或 2xx 但响应非 JSON 均返回 unknown + 同一 requestKey；4xx 明确拒绝保持 rejected（B3）。
- 稳定 requestKey 由 `sha256(bytes) + ledgerId + alias` 派生；请求超时/响应丢失返回 unknown + 同一 requestKey，不换键重建。
- 工具返回最小批次头并引导使用 MCP `list_bill_batches`/`preview`/`prepare`/`commit`；不声称上传即入账。

### 9.5 验证（本地/隔离）

- 后端：候选（与主树逐字节同源）23 SDK + 6 Servlet + 6 真实 HTTP/MySQL ingress + 9 既有 MySQL + 3 既有 commit HTTP = 47 通过（含新增中文文件名解码单测）。覆盖 >2^53 账本 ID 字符串全链路、无网站 JWT 上传、list/preview/prepare/commit、同 key 并发/重试、冲突/超限/旧 scope/越权/撤销/过期、上传后撤销 unknown 不回显。
- 插件纯逻辑：Node 9 项通过；含真实 `Headers` 构造校验的中文文件名、`captureConnection` 捕获后 resolve、502 HTML → unknown 保留自定义 requestKey、403 HTML 保持 rejected。
- 真实宿主生命周期（OpenCode 2.3.2，隔离 fixture，仅固定 origin 常量替换为 loopback）：初始 `disabled=true` 时调用返回 `connection_unavailable`，使用不存在的文件且未读取、未发请求、未建批；改为启用后 `/mcp` 真实握手成功（15 个 MCP 工具）；撤销 token1 并把配置轮换到 token2 后重连，上传成功证明未发送旧 header；再次 `disabled=true` 后调用仍 `connection_unavailable`，批次数不变。
- 真实宿主中文文件名（同一修后插件、真实注册工具 executor）：GB18030 合成 CSV 直传隔离后端建批，同文件同键重复上传仍同一批；随后经 MCP 完成 list/preview/prepare/commit（1 笔账单，commit 重试 receipt 相同、无重复入账）。全链无网站 JWT、无真实文件/Token/域名；该隔离库的批次/账单 ID 与钱包余额变化值详见仓外《数据变更记录》（BitLedger-local，本地）。
- 权限拒绝（fresh）：session `webfetch=deny` 时同一工具 executor 抛 `Permission denied: webfetch`，API 500，批次数不变，未发上传请求。
- 生产插件加载：当前宿主目录已列出 `bitledger_bill_import.upload_bill_batch`（生产固定域名版本），仅证明随项目加载与工具注册，**未调用**。
- 生产最小健康（2026-11-19，严格 TLS）：根 200 / 3,609,944 / `6b24bd9b…`；sw/manifest 未变；匿名 `/api/auth/me` 401、`/api/v3/api-docs` 404、`/api/mcp` 无 Bearer 401、新 `POST /api/mcp/bill-batch/upload` 无 Bearer 空 body 401；服务端本地 `/auth/me`、`/mcp`、`/mcp/bill-batch/upload` 均 401。new PID 1044001 / Invocation `155d2893…` / NRestarts=0；OpenCode 目录 disconnect→connect 后 connected，15 工具含 `list_bill_batches`（`ledgerId: string \| number`）。未创建生产 Token、未上传账单、未调用 prepare/commit。
- 未验：插件源文件不在本次后端发布包内；真实生产 Token/真实账单上传、真实 `ledger.webswb.cn` 认证业务链、Nginx `/api` 映射的真实文件上传、真实入账未验；375px/真机/PWA 未验。

## 十、2026-11-27/28 受限补录（2026-11-28 已上线并关停；单笔 A1 已入账）

> 状态（2026-11-28）：本节能力已真实上线，并在用户明确授权窗口内完成单笔 A1 入账后当日关停；RID、pins、回执、健康与关停事实以[上线部署文档](上线部署文档.md)顶部为唯一来源，此处不复制。本节只保留增量契约与验证边界，不改变第八、九节及 11/16–11/25 已发布历史。12 笔活动奖励仍未纳入且不可写。

### 10.1 入口与开关

- 新 MCP 工具 `commit_approved_bill_entries`，参数只有 `operation=submit|receipt` 与 `manifestSha256`；客户端不能提供或覆盖金额、方向、时间、来源指纹、分类/钱包、行选择或跳过项。
- 同时要求 `bitledger.bill-batch.enabled`（`BILL_BATCH_ENABLED`）、`bitledger.mcp-write.enabled`（`MCP_WRITE_ENABLED`）与 `bitledger.mcp-restricted-commit.enabled`（`MCP_RESTRICTED_COMMIT_ENABLED`）三个开关开启；专用清单位置/摘要为 `MCP_RESTRICTED_COMMIT_MANIFEST_FILE`、`MCP_RESTRICTED_COMMIT_MANIFEST_SHA256`。默认全部关闭，未配置清单一律拒绝。
- 仅新签 `write`/`write_remark` 档可执行；不新增 scope，不扩大普通 write，不改变旧 `read`/`read_with_remark`/`bill_draft`/`bill_import`/`bill_apply*`/`bill_structured*` 语义。
- 清单绑定单账本、指定有效 Token ID、固定 `requestKey`、短期有效期（不超过 7 天）；服务端对规范化清单计算 SHA-256，配置摘要与调用方摘要都必须一致。清单增删行、替换字段或未知字段都会导致整次拒绝。

### 10.2 执行与回执

- 清单行按固定顺序映射为内部批次行号（1..N）；客户端只看到行序、结果、脱敏原因和允许的 `billId`，不返回清单摘要、来源交易号、完整备注、账号或原文件。
- 外部边界错误（清单/摘要/Token/账本/有效期/归属绑定）整次拒绝；单行可预期的业务证据不足或已存在映射为该行 `NOT_ELIGIBLE` / `REJECTED` / `ALREADY_COMMITTED` / `DELETED_SOURCE`，同一清单其余合格行仍可写入。
- 内部批次为独立 `RESTRICTED_COMMIT` 来源；合格行复用既有 `createImportedBill`、来源唯一键和钱包余额更新，未验证行保持 `PENDING`，不得被旧 `preview/prepare/update/confirm/apply/reconcile/receipt` 入口接管。
- 合格行、来源唯一键、钱包余额与包含全部清单行状态的最终回执在同一事务提交；数据库或事务异常整笔回滚，不把异常伪装成待核。零合格时持久化逐行回执但不写账单/钱包；相同 `requestKey` + 相同清单摘要重放返回同一份完整回执，即使只写入部分合格行。
- 新增两个 MCP 错误码：`1_021_000_019`（受限补录未启用/未配置清单）、`1_021_000_020`（已批准清单校验未通过或证据不足，整批拒绝，未写入）。撤销后不再返回回执内容；回执查询须在清单有效期内用原摘要。

### 10.3 A1 与活动奖励的边界

- A1 只接受旧 `LOCAL_STRUCTURED` 部分回执中该行 `REJECTED` + `HISTORY_SUSPECTED_OVERLAP` + 无 `billId` 的绑定；既有账单的“完整不同源映射”以已入批次行 + `committed_source_key` + 旧回执关系核证，账单备注被改成纯商户名不影响该核证。同源既有、已删除、唯一映射不足、多候选/超限、清单后证据变化均按行失败关闭；原批次/行/回执不修改。
- 活动奖励仍保留服务端固化的“其他”类型、成功收入、逐笔来源身份、金额/时间与真钱/零钱钱包校验；但按日无“汇总”字样或同额未命中**不能证明**未被不等额历史日汇总覆盖。现有存储没有可复核的“历史覆盖”权威证据，故 11/27/28 候选把所有仍合格的奖励行按行置为 `NOT_ELIGIBLE/COVERAGE_UNPROVEN`，**不承诺当前真实 12 笔可写**；需另行提供可复核的服务端覆盖证据后才可放宽。
- 并发/锁：来源批次/行、候选账单范围与钱包按固定顺序加锁；候选扫描使用 `FOR UPDATE` 范围锁。隔离测试基于MySQL默认 REPEATABLE READ + `FOR UPDATE` 范围锁，已用“普通账单写入事务中先插入未提交同额候选、受限补录并发检查”的测试验证串行；真实生产隔离级别、事务重试与多实例锁争用仍未验证。

### 10.4 本地验证（不代表生产）

- 真实隔离 MySQL `127.0.0.1:3317`，原 datadir `<本机临时目录>\bitledger-it-mysql-20261122120846\data`、schema `bitledger_batch_it`；仅合成用户/钱包/交易号，未导入真实账单。
- 候选 `McpRestrictedCommitMysqlIT` 10 项、`McpRestrictedCommitHttpIT` 2 项、清单单测 5 项通过；覆盖默认关闭、Token/账本/有效期绑定、A1 备注被改为商户名仍可经批次行消歧、同源/删除/多候选按行状态、混合 1 合格 A1 + 12 奖励的逐行回执、零合格回执/重放、注入事务异常整笔回滚、普通写入并发范围锁。
- 既有 `McpServerSdkCompatibilityTest`、`McpBillStructuredMysqlIT`、`McpBillApplyMysqlIT`、`McpBillStructuredHttpIT` 回归通过；`BillBatchMysqlIT` 的 2 项私有备注断言在未修改的 11/26 基线同样失败，属基线测试/解析口径不一致，未在本增量修复。
- 该轮未验：生产部署/开关启用/真实 Token/真实账单、真实历史日汇总覆盖证据、真实宿主 MCP 调用、多实例锁争用；当轮未发布、未写真实账、未改认证。该轮之后本能力已真实上线并在单笔 A1 入账后关停，生产事实见[上线部署文档](上线部署文档.md)顶部；本地隔离结论不因此升级为业务验收。

