import { Plugin } from "@opencode/plugin"
import { readFile, stat } from "node:fs/promises"
import path from "node:path"
import {
  MAX_PDF_BYTES,
  buildApplyRequestKeyAsync,
  buildRequestKey,
  buildRemarkRepairUrl,
  buildUploadUrl,
  callMcpTool,
  captureConnection,
  freezeApplyPlan,
  isPdfBytes,
  repairBillRemarks,
  resolveConnection,
  resolveMcpUrl,
  sameApplyPlan,
  tryAcquireApplyLock,
  releaseApplyLock,
  uploadBillBatch,
  uploadByteLimit,
} from "./core.mjs"

const PRODUCTION_ORIGIN = "https://ledger.webswb.cn"
const MAX_FILENAME = 255
const MAX_MANIFEST_BYTES = 256 * 1024

type UploadInput = {
  localFilePath: string
  ledgerId: string
  sourceAccountAlias: string
  requestKey?: string
}

type RepairInput = {
  localManifestPath: string
  ledgerId: string
}

function normalizePath(value: string): string {
  return value.replace(/\\/g, "/")
}

function isExternal(ctx: any, filePath: string): boolean {
  const file = normalizePath(filePath).toLowerCase()
  const roots = [ctx.location?.directory, ctx.location?.project?.directory, ctx.location?.project?.canonical]
    .filter((v): v is string => typeof v === "string" && v.length > 0)
    .map((v) => normalizePath(v).replace(/\/+$/, "").toLowerCase())
  return !roots.some((root) => file.startsWith(root + "/"))
}

function parentDir(filePath: string): string {
  const normalized = normalizePath(filePath)
  const index = normalized.lastIndexOf("/")
  return index > 0 ? normalized.slice(0, index) : normalized
}

function sanitizeFilename(filePath: string): string {
  let name = path.basename(filePath).replace(/[\r\n]/g, "").trim()
  if (!name) name = "upload"
  return name.length > MAX_FILENAME ? name.slice(0, MAX_FILENAME) : name
}

function formatResult(result: any): string {
  if (result.kind === "ok") {
    return JSON.stringify({
      status: "ok",
      ...result.batch,
      next: "草稿已创建但未入账；请用 MCP list_bill_batches/preview_bill_batch/prepare_bill_batch/commit_bill_batch，所有 ID 使用字符串。",
    })
  }
  if (result.kind === "unknown") {
    return JSON.stringify({
      status: "unknown",
      requestKey: result.requestKey,
      message: "上传结果不确定：草稿可能已创建，不要换 requestKey 重建；用同一 requestKey 重试或到站内批次列表核对。",
    })
  }
  if (result.kind === "aborted") {
    return JSON.stringify({
      status: "aborted",
      requestKey: result.requestKey,
      message: "请求已取消；若请求可能已发出，请用同一 requestKey 核对，勿换键重建。",
    })
  }
  return JSON.stringify({
    status: "error",
    error: result.error,
    code: result.code,
    message: result.message,
  })
}

function formatRepairResult(result: any): string {
  if (result.kind === "ok") {
    return JSON.stringify({
      status: "ok",
      ...result.receipt,
      note: "只更新仍为系统占位的备注；人工改写/已删除/来源不符的行保持原值；重试只会跳过已生效行。",
    })
  }
  if (result.kind === "unknown") {
    return JSON.stringify({
      status: "unknown",
      message: result.message || "执行结果不确定；用同一清单重试只会跳过已生效行。",
    })
  }
  if (result.kind === "aborted") {
    return JSON.stringify({ status: "aborted", message: "请求已取消；可能已写入部分行，重试会跳过已生效行。" })
  }
  return JSON.stringify({
    status: "error",
    error: result.error,
    code: result.code,
    message: result.message,
  })
}

function formatApplyResult(result: any): string {
  if (result.kind === "ok") {
    const vo = result.value || {}
    return JSON.stringify({
      status: "ok",
      batchId: vo.batchId == null ? undefined : String(vo.batchId),
      ledgerId: vo.ledgerId == null ? undefined : String(vo.ledgerId),
      version: vo.version,
      submittedCount: vo.submittedCount,
      incomeAmount: vo.incomeAmount,
      expenseAmount: vo.expenseAmount,
      rows: Array.isArray(vo.rows)
        ? vo.rows.map((row: any) => ({
            rowNo: row.rowNo,
            result: row.result,
            reasonCode: row.reasonCode,
            billId: row.billId == null ? undefined : String(row.billId),
          }))
        : [],
    })
  }
  return JSON.stringify({
    status: result.kind,
    error: result.error,
    code: result.code,
    message: result.message,
  })
}

export default Plugin.define({
  id: "bitledger-bill-import",
  async setup(ctx) {
    if (!ctx.permission?.assert) {
      throw new Error("当前 OpenCode 宿主缺少 permission.assert，拒绝加载本地账单接入插件")
    }

    let connectionSnapshot: { type: string; url: string; headers: Record<string, string> } | null = null
    await ctx.mcp.transform((editor) => {
      connectionSnapshot = captureConnection(editor.get("bitledger"))
    })

    async function assertFilePermission(session: any, filePath: string) {
      const source = { type: "tool" as const, messageID: session.messageID, id: session.id }
      await ctx.permission.assert({
        sessionID: session.sessionID,
        agent: session.agent,
        source,
        action: "read",
        resources: [filePath],
        save: [filePath],
      })
      if (isExternal(ctx, filePath)) {
        await ctx.permission.assert({
          sessionID: session.sessionID,
          agent: session.agent,
          source,
          action: "external_directory",
          resources: [parentDir(filePath) + "/*"],
          save: [],
        })
      }
    }

    async function runUpload(input: UploadInput, session: any) {
      const connection = connectionSnapshot
        ? resolveConnection(connectionSnapshot, PRODUCTION_ORIGIN)
        : null
      if (!connection) {
        return {
          kind: "rejected",
          error: "connection_unavailable",
          message: "当前 bitledger 连接不可用或不是 https://ledger.webswb.cn 同源；未读取文件。",
        }
      }
      const ledgerId = String(input.ledgerId ?? "").trim()
      const alias = String(input.sourceAccountAlias ?? "").trim()
      if (!/^[0-9]{1,19}$/.test(ledgerId)) {
        return { kind: "rejected", error: "invalid_ledger_id", message: "ledgerId 必须是十进制字符串" }
      }
      if (!alias || alias.length > 64) {
        return { kind: "rejected", error: "invalid_source_alias", message: "sourceAccountAlias 不能为空且不超过 64 字符" }
      }
      if (input.requestKey != null && String(input.requestKey).trim().length > 64) {
        return { kind: "rejected", error: "invalid_request_key", message: "requestKey 不能超过 64 字符" }
      }
      const filePath = path.isAbsolute(input.localFilePath)
        ? input.localFilePath
        : path.resolve(ctx.location.directory, input.localFilePath)

      await assertFilePermission(session, filePath)
      const info = await stat(filePath)
      if (!info.isFile()) {
        return { kind: "rejected", error: "not_a_file", message: "localFilePath 不是普通文件" }
      }
      if (info.size > MAX_PDF_BYTES) {
        return { kind: "rejected", error: "file_too_large", message: "文件超过 5MiB 上限" }
      }
      const bytes = new Uint8Array(await readFile(filePath))
      if (bytes.byteLength === 0) {
        return { kind: "rejected", error: "file_empty", message: "文件为空" }
      }
      const byteLimit = uploadByteLimit(bytes)
      if (bytes.byteLength > byteLimit) {
        return {
          kind: "rejected",
          error: "file_too_large",
          message: isPdfBytes(bytes) ? "PDF 超过 5MiB 上限" : "非 PDF 文件超过 1MiB 上限",
        }
      }
      const requestKey = input.requestKey?.trim()
        || await buildRequestKey(bytes, ledgerId, alias)
      const uploadUrl = buildUploadUrl(connection.origin, ledgerId, alias, requestKey)
      await ctx.permission.assert({
        sessionID: session.sessionID,
        agent: session.agent,
        source: { type: "tool" as const, messageID: session.messageID, id: session.id },
        action: "webfetch",
        resources: [uploadUrl],
        save: [uploadUrl],
      })
      return uploadBillBatch({
        origin: connection.origin,
        authorization: connection.authorization,
        bytes,
        filename: sanitizeFilename(filePath),
        ledgerId,
        sourceAccountAlias: alias,
        requestKey,
        signal: session.signal,
      })
    }

    async function runRemarkRepair(input: RepairInput, session: any) {
      const connection = connectionSnapshot
        ? resolveConnection(connectionSnapshot, PRODUCTION_ORIGIN)
        : null
      if (!connection) {
        return {
          kind: "rejected",
          error: "connection_unavailable",
          message: "当前 bitledger 连接不可用或不是 https://ledger.webswb.cn 同源；未读取清单。",
        }
      }
      const ledgerId = String(input.ledgerId ?? "").trim()
      if (!/^[0-9]{1,19}$/.test(ledgerId)) {
        return { kind: "rejected", error: "invalid_ledger_id", message: "ledgerId 必须是十进制字符串" }
      }
      const filePath = path.isAbsolute(input.localManifestPath)
        ? input.localManifestPath
        : path.resolve(ctx.location.directory, input.localManifestPath)

      await assertFilePermission(session, filePath)
      const info = await stat(filePath)
      if (!info.isFile()) {
        return { kind: "rejected", error: "not_a_file", message: "localManifestPath 不是普通文件" }
      }
      if (info.size > MAX_MANIFEST_BYTES) {
        return { kind: "rejected", error: "manifest_too_large", message: "清单文件超过 256KiB 上限" }
      }
      let doc: any
      try {
        doc = JSON.parse(await readFile(filePath, "utf8"))
      } catch {
        return { kind: "rejected", error: "invalid_manifest", message: "清单文件不是合法 JSON" }
      }
      if (!doc || typeof doc !== "object" || Array.isArray(doc)) {
        return { kind: "rejected", error: "invalid_manifest", message: "清单文件必须是 JSON 对象" }
      }
      for (const key of Object.keys(doc)) {
        if (!["ledgerId", "purpose", "rows"].includes(key)) {
          return { kind: "rejected", error: "invalid_manifest", message: "清单文件包含未知字段" }
        }
      }
      if (doc.ledgerId != null && String(doc.ledgerId) !== ledgerId) {
        return { kind: "rejected", error: "manifest_ledger_mismatch", message: "清单文件账本与参数不一致" }
      }
      const url = buildRemarkRepairUrl(connection.origin, ledgerId)
      await ctx.permission.assert({
        sessionID: session.sessionID,
        agent: session.agent,
        source: { type: "tool" as const, messageID: session.messageID, id: session.id },
        action: "webfetch",
        resources: [url],
        save: [url],
      })
      return repairBillRemarks({
        origin: connection.origin,
        authorization: connection.authorization,
        ledgerId,
        purpose: doc.purpose,
        rows: doc.rows,
        signal: session.signal,
      })
    }

    async function fetchPreview(mcpUrl: string, authorization: string, batchId: string, signal: any) {
      let header: any = null
      const rows: any[] = []
      for (let pageNo = 1; pageNo <= 20; pageNo++) {
        const reply = await callMcpTool({
          mcpUrl,
          authorization,
          name: "preview_bill_batch",
          arguments: { batchId, pageNo, pageSize: 100 },
          signal,
        })
        if (reply.kind !== "ok") return reply
        const page = reply.value || {}
        header = header || page
        const pageRows = Array.isArray(page.rows) ? page.rows : []
        rows.push(...pageRows)
        if (pageRows.length < 100) break
      }
      if (!header) {
        return { kind: "rejected", error: "preview_missing", message: "没有读取到批次预览" }
      }
      return { kind: "ok", value: { ...header, rows } }
    }

    async function loadWalletNames(mcpUrl: string, authorization: string, ledgerId: string, signal: any) {
      const reply = await callMcpTool({
        mcpUrl,
        authorization,
        name: "get_wallet_assets",
        arguments: { ledgerId },
        signal,
      })
      if (reply.kind !== "ok") return reply
      const names: Record<string, string> = {}
      const groups = Array.isArray(reply.value?.groups) ? reply.value.groups : []
      for (const group of groups) {
        for (const wallet of Array.isArray(group?.wallets) ? group.wallets : []) {
          if (wallet?.id != null && typeof wallet.name === "string") names[String(wallet.id)] = wallet.name
        }
      }
      return { kind: "ok", value: names }
    }

    async function loadCategoryNames(mcpUrl: string, authorization: string, ledgerId: string, signal: any) {
      const reply = await callMcpTool({
        mcpUrl,
        authorization,
        name: "list_categories",
        arguments: { ledgerId },
        signal,
      })
      if (reply.kind !== "ok") return reply
      const names: Record<string, string> = {}
      for (const category of Array.isArray(reply.value?.items) ? reply.value.items : []) {
        if (category?.id != null && typeof category.name === "string") names[String(category.id)] = category.name
      }
      return { kind: "ok", value: names }
    }

    async function runApply(input: { batchId: string; externalExpenseRows?: any[]; confirmedWalletRows?: any[] }, session: any) {
      const sessionID = String(session?.sessionID ?? "")
      if (!sessionID) {
        return { kind: "rejected", error: "session_unavailable", message: "当前工具缺少会话标识，拒绝执行入账" }
      }
      if (!tryAcquireApplyLock(sessionID)) {
        return { kind: "rejected", error: "apply_in_progress", message: "同一会话已有入账确认在进行，拒绝并发第二次" }
      }
      try {
        return await runApplyInner(input, session)
      } finally {
        releaseApplyLock(sessionID)
      }
    }

    async function runApplyInner(input: { batchId: string; externalExpenseRows?: any[]; confirmedWalletRows?: any[] }, session: any) {
      const batchId = String(input.batchId ?? "").trim()
      if (!/^[0-9]{1,19}$/.test(batchId)) {
        return { kind: "rejected", error: "invalid_batch_id", message: "batchId 必须是十进制字符串" }
      }
      const externalExpenseRows = input.externalExpenseRows == null ? [] : input.externalExpenseRows
      const confirmedWalletRows = input.confirmedWalletRows == null ? [] : input.confirmedWalletRows
      if (!Array.isArray(externalExpenseRows) || !Array.isArray(confirmedWalletRows)) {
        return { kind: "rejected", error: "invalid_external_rows", message: "externalExpenseRows/confirmedWalletRows 必须是数组" }
      }
      const connection = connectionSnapshot
        ? resolveConnection(connectionSnapshot, PRODUCTION_ORIGIN)
        : null
      const mcpUrl = connectionSnapshot
        ? resolveMcpUrl(connectionSnapshot, PRODUCTION_ORIGIN)
        : null
      if (!connection || !mcpUrl) {
        return { kind: "rejected", error: "connection_unavailable", message: "当前 bitledger 连接不可用或不是同一 MCP 端点" }
      }
      const preview = await fetchPreview(mcpUrl, connection.authorization, batchId, session.signal)
      if (preview.kind !== "ok") return preview
      const ledgerId = preview.value?.ledgerId
      if (ledgerId == null) {
        return { kind: "rejected", error: "ledger_missing", message: "批次缺少归属账本" }
      }
      const [wallets, categories] = await Promise.all([
        loadWalletNames(mcpUrl, connection.authorization, String(ledgerId), session.signal),
        loadCategoryNames(mcpUrl, connection.authorization, String(ledgerId), session.signal),
      ])
      if (wallets.kind !== "ok") return wallets
      if (categories.kind !== "ok") return categories
      const frozen = freezeApplyPlan(preview.value, wallets.value, categories.value, 50, externalExpenseRows, confirmedWalletRows)
      if (!frozen.submittedCount) {
        return { kind: "rejected", error: "no_ready_rows", message: "当前批次没有已映射且未入账的 ready 行" }
      }
      if (frozen.rowsTruncated) {
        return {
          kind: "rejected",
          error: "selection_too_large",
          message: "ready 行超过 50，当前确认页不能展示全部选集；未提交，请分批或使用站内确认",
        }
      }
      const requestKey = await buildApplyRequestKeyAsync(frozen.batchId, frozen.version, frozen.contentHash)

      let sessionInfo: any
      try {
        sessionInfo = await ctx.session.get({ sessionID: session.sessionID })
      } catch {
        return { kind: "rejected", error: "permission_binding_unavailable", message: "当前宿主无法读取会话权限，拒绝执行入账" }
      }
      const previousPermissions = sessionInfo?.permissions
      if (!Array.isArray(previousPermissions)) {
        return { kind: "rejected", error: "permission_binding_unavailable", message: "当前宿主未提供会话权限快照，拒绝执行入账" }
      }
      if (previousPermissions.some((rule: any) => rule
          && rule.action === "bitledger_bill_apply" && rule.effect === "deny")) {
        return { kind: "rejected", error: "permission_denied", message: "当前会话明确拒绝 bitledger_bill_apply" }
      }
      const askRule = { action: "bitledger_bill_apply", resource: "*", effect: "ask" }
      try {
        await ctx.session.update({
          sessionID: session.sessionID,
          permissions: [...previousPermissions, askRule],
        })
      } catch {
        return { kind: "rejected", error: "permission_binding_unavailable", message: "当前宿主无法安装一次性确认规则，拒绝执行入账" }
      }

      let permissionRestoreFailed = false
      try {
        await ctx.permission.assert({
          sessionID: session.sessionID,
          agent: session.agent,
          source: { type: "tool" as const, messageID: session.messageID, id: session.id },
          action: "bitledger_bill_apply",
          resources: [frozen.batchId],
          save: [],
          metadata: {
            title: "BitLedger 批量入账",
            batchId: frozen.batchId,
            ledgerId: frozen.ledgerId,
            version: frozen.version,
            contentHash: frozen.contentHash,
            submittedCount: frozen.submittedCount,
            expenseAmount: frozen.expenseAmount,
            incomeAmount: frozen.incomeAmount,
            rows: frozen.rows,
            externalExpenseCount: frozen.externalRows.length,
            externalExpenseRows: frozen.externalRows,
            confirmedWalletCount: frozen.walletRows.length,
            confirmedWalletRows: frozen.walletRows,
            rowsTruncated: frozen.rowsTruncated,
            note: "仅批准本次冻结的实际选集/钱包/金额；标记为对外支出的微信转账仅在本次显式列出的行/钱包内生效。版本、内容、行或金额变化不会沿用。",
          },
        })
      } finally {
        try {
          await ctx.session.update({ sessionID: session.sessionID, permissions: previousPermissions })
        } catch {
          permissionRestoreFailed = true
        }
      }
      if (permissionRestoreFailed) {
        return {
          kind: "rejected",
          error: "permission_restore_failed",
          message: "确认后无法恢复会话权限，未提交入账；请检查宿主权限状态",
        }
      }

      const verify = await fetchPreview(mcpUrl, connection.authorization, batchId, session.signal)
      if (verify.kind !== "ok") return verify
      if (!sameApplyPlan(frozen, verify.value, wallets.value, categories.value, 50, externalExpenseRows, confirmedWalletRows)) {
        return {
          kind: "rejected",
          error: "preview_changed",
          message: "确认后批次版本/内容/选集/金额/告警已变化，未提交；请重新预览并确认",
        }
      }

      return callMcpTool({
        mcpUrl,
        authorization: connection.authorization,
        name: "apply_bill_import",
        arguments: {
          batchId: frozen.batchId,
          expectedVersion: frozen.version,
          contentHash: frozen.contentHash,
          requestKey,
          rows: frozen.allRows.map((row: any) => ({
            rowNo: row.rowNo,
            categoryId: row.categoryId,
            walletId: row.walletId,
          })),
          externalExpenseRows: frozen.externalRows.length
            ? frozen.externalRows.map((row: any) => ({
              rowNo: row.rowNo,
              categoryId: row.categoryId,
              walletId: row.walletId,
            }))
            : undefined,
          confirmedWalletRows: frozen.walletRows.length
            ? frozen.walletRows.map((row: any) => ({
              rowNo: row.rowNo,
              categoryId: row.categoryId,
              walletId: row.walletId,
            }))
            : undefined,
        },
        signal: session.signal,
      })
    }

    await ctx.tool.transform((editor) => {
      editor.add({
        name: "upload_bill_batch",
        description: "读取本机一个账单文件（支付宝 GB18030 CSV / 微信 XLSX ≤1MiB；浦发文本型 PDF 按魔数 ≤5MiB）并以当前 bitledger MCP 连接凭据上传到 "
          + "https://ledger.webswb.cn 创建批量账单草稿。只创建草稿、不入账；不读取/输出 Token，不向模型传原文件内容。扫描 PDF 只生成待核占位行。"
          + "参数：localFilePath(必填,绝对路径或项目内相对路径), ledgerId(必填,字符串), sourceAccountAlias(必填,owner明确来源账户别名，不是钱包), requestKey(可选恢复键)。",
        input: {
          type: "object",
          properties: {
            localFilePath: { type: "string", description: "本机账单文件路径（绝对路径或项目内相对路径）" },
            ledgerId: { type: "string", description: "目标账本编号（十进制字符串，不得超过 19 位）" },
            sourceAccountAlias: { type: "string", description: "owner 明确选择的来源账户别名（不是钱包，最长 64）" },
            requestKey: { type: "string", description: "可选恢复键（1~64 字符；不传则由文件字节+账本+别名稳定生成）" },
          },
          required: ["localFilePath", "ledgerId", "sourceAccountAlias"],
          additionalProperties: false,
        },
        options: { namespace: "bitledger_bill_import", codemode: true },
        execute: async (input: any, session: any) => {
          const result = await runUpload(input as UploadInput, session)
          return { content: formatResult(result) }
        },
      })

      editor.add({
        name: "apply_bill_batch",
        description: "对当前批次执行一次 owner 确认后的精确选集入账：先读取同一账本授权批次的实际 preview，"
          + "冻结版本/内容摘要/实际 ready 行号/分类/钱包/金额/弱告警；通过 OpenCode 宿主 permission.assert 展示"
          + "本次实际写选集与金额，仅对本次调用有效，不保存 always allow。确认后再次 preview 校验版本/内容/选集/金额/告警未变，"
          + "才用原冻结参数调用现有 MCP apply_bill_import；拒绝/变更/无 ready 不提交。"
          + "微信转账只有在行 reasonCode=EXTERNAL_PAYMENT_CONFIRM 且 externalExpenseRows 显式列出 rowNo/categoryId/walletId 时，"
          + "才按本人确认的“记为对外支出”纳入；同轨多钱包的 ready 行只有 confirmedWalletRows 显式列出具体钱包时才绕过歧义；"
          + "未传时仍只处理 ready 行。"
          + "不接受模型传入金额、方向、时间、来源；externalExpenseRows 仅选择已有行/分类/钱包，不改变金额。",
        input: {
          type: "object",
          properties: {
            batchId: { type: "string", description: "当前 owner 授权账本内的批量草稿批次编号（十进制字符串）" },
            externalExpenseRows: {
              type: "array",
              description: "本人明确确认为对外支出的微信转账行；仅用于 reasonCode=EXTERNAL_PAYMENT_CONFIRM 的行，须显式给出分类与钱包",
              maxItems: 50,
              items: {
                type: "object",
                properties: {
                  rowNo: { type: "integer" },
                  categoryId: { type: "string" },
                  walletId: { type: "string" },
                },
                required: ["rowNo", "categoryId", "walletId"],
                additionalProperties: false,
              },
            },
            confirmedWalletRows: {
              type: "array",
              description: "本人明确选择具体钱包的同轨歧义行（ready 且带多个钱包提醒），须显式给出分类与钱包",
              maxItems: 50,
              items: {
                type: "object",
                properties: {
                  rowNo: { type: "integer" },
                  categoryId: { type: "string" },
                  walletId: { type: "string" },
                },
                required: ["rowNo", "categoryId", "walletId"],
                additionalProperties: false,
              },
            },
          },
          required: ["batchId"],
          additionalProperties: false,
        },
        options: { namespace: "bitledger_bill_import", codemode: true },
        execute: async (input: any, session: any) => {
          const result = await runApply(input as { batchId: string; externalExpenseRows?: any[]; confirmedWalletRows?: any[] }, session)
          return { content: formatApplyResult(result) }
        },
      })

      editor.add({
        name: "repair_bill_remarks",
        description: "把本机一份已批准的备注修复清单（≤125 行，短备注 + 批次/行号/账单/来源指纹）"
          + "以当前 bitledger MCP 连接凭据投递到固定同源专用入口，仅对仍为系统占位（批量导入 + 类别）的账单备注做条件更新。"
          + "不读取/输出 Token，不创建账单、不入账、不改金额/钱包/分类/时间，不回传备注内容；只返回 changed/skipped/conflicts 计数与行号状态。"
          + "参数：localManifestPath(必填,本机 JSON 清单路径), ledgerId(必填,字符串,须与清单一致)。",
        input: {
          type: "object",
          properties: {
            localManifestPath: { type: "string", description: "本机清单 JSON 路径（绝对路径或项目内相对路径）" },
            ledgerId: { type: "string", description: "唯一授权账本编号（十进制字符串）" },
          },
          required: ["localManifestPath", "ledgerId"],
          additionalProperties: false,
        },
        options: { namespace: "bitledger_bill_import", codemode: true },
        execute: async (input: any, session: any) => {
          const result = await runRemarkRepair(input as RepairInput, session)
          return { content: formatRepairResult(result) }
        },
      })
    })
  },
})
