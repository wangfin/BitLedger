// Pure helpers for the BitLedger local bill-import plugin.
// No filesystem, config, or secret access here; the host plugin owns those.

export const UPLOAD_PATH = "/api/mcp/bill-batch/upload";
export const MAX_UPLOAD_BYTES = 1024 * 1024;
export const MAX_PDF_BYTES = 5 * 1024 * 1024;

// 历史备注专用修复：固定同源专用入口（与批量上传/入账完全分离）
export const REMARK_REPAIR_PATH = "/api/mcp/bill-remark-repair/apply";
export const MAX_REMARK_ROWS = 125;
export const MAX_REMARK_CHARS = 128;

function hex(bytes) {
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

export function isPdfBytes(bytes) {
  if (!(bytes instanceof Uint8Array) || bytes.byteLength < 5) return false;
  return bytes[0] === 0x25 && bytes[1] === 0x50 && bytes[2] === 0x44 && bytes[3] === 0x46 && bytes[4] === 0x2d;
}

const applyLocks = new Set()

export function tryAcquireApplyLock(sessionID) {
  const key = String(sessionID || "")
  if (!key || applyLocks.has(key)) return false
  applyLocks.add(key)
  return true
}

export function releaseApplyLock(sessionID) {
  const key = String(sessionID || "")
  if (key) applyLocks.delete(key)
}

export function uploadByteLimit(bytes) {
  return isPdfBytes(bytes) ? MAX_PDF_BYTES : MAX_UPLOAD_BYTES;
}

async function sha256(data) {
  const digest = await globalThis.crypto.subtle.digest("SHA-256", data);
  return hex(new Uint8Array(digest));
}

export function resolveAuthorization(headers, env = globalThis.process?.env ?? {}) {
  if (!headers || typeof headers !== "object") return null;
  const key = Object.keys(headers).find((k) => k.toLowerCase() === "authorization");
  if (!key) return null;
  const raw = String(headers[key] ?? "").trim();
  if (!raw) return null;
  const envMatch = /^Bearer\s+\{env:([A-Za-z_][A-Za-z0-9_]*)\}$/.exec(raw)
    || /^\{env:([A-Za-z_][A-Za-z0-9_]*)\}$/.exec(raw);
  if (envMatch) {
    const value = env[envMatch[1]];
    if (!value || !String(value).trim()) return null;
    const token = String(value).trim();
    return /^Bearer\s+/i.test(token) ? token : `Bearer ${token}`;
  }
  const literal = /^Bearer\s+(\S+)$/.exec(raw);
  return literal ? `Bearer ${literal[1]}` : null;
}

export function captureConnection(config) {
  if (!config || config.disabled === true || config.type !== "remote") return null;
  if (typeof config.url !== "string" || !config.url) return null;
  if (!config.headers || typeof config.headers !== "object") return null;
  const key = Object.keys(config.headers).find((k) => k.toLowerCase() === "authorization");
  if (!key) return null;
  const value = config.headers[key];
  if (typeof value !== "string" || !value.trim()) return null;
  return { type: "remote", url: config.url, headers: { Authorization: value } };
}

export function resolveConnection(config, allowedOrigin, env = globalThis.process?.env ?? {}) {
  if (!config || config.type !== "remote" || config.disabled === true) return null;
  let configured;
  let allowed;
  try {
    configured = new URL(config.url);
    allowed = new URL(allowedOrigin);
  } catch {
    return null;
  }
  if (configured.origin !== allowed.origin) return null;
  if (configured.protocol !== allowed.protocol) return null;
  const authorization = resolveAuthorization(config.headers, env);
  if (!authorization) return null;
  return { origin: allowed.origin, authorization };
}

export function resolveMcpUrl(config, allowedOrigin) {
  if (!config || config.type !== "remote" || config.disabled === true) return null;
  try {
    const configured = new URL(config.url);
    const allowed = new URL(allowedOrigin);
    if (configured.origin !== allowed.origin) return null;
    return configured.toString();
  } catch {
    return null;
  }
}

export async function buildRequestKey(bytes, ledgerId, sourceAccountAlias) {
  if (!(bytes instanceof Uint8Array)) throw new Error("invalid bytes");
  const bytesHash = await sha256(bytes);
  const material = new TextEncoder().encode(`${bytesHash}|${ledgerId}|${sourceAccountAlias}`);
  return sha256(material);
}

export function buildUploadUrl(origin, ledgerId, sourceAccountAlias, requestKey) {
  const base = String(origin).replace(/\/+$/, "");
  return `${base}${UPLOAD_PATH}?ledgerId=${encodeURIComponent(ledgerId)}`
    + `&sourceAccountAlias=${encodeURIComponent(sourceAccountAlias)}`
    + `&requestKey=${encodeURIComponent(requestKey)}`;
}

export function validLedgerId(value) {
  return typeof value === "string" && /^[0-9]{1,19}$/.test(value.trim());
}

export function validRequestKey(value) {
  return typeof value === "string" && value.trim().length >= 1 && value.trim().length <= 64;
}

export function validAlias(value) {
  return typeof value === "string" && value.trim().length >= 1 && value.trim().length <= 64;
}

const CANONICAL_ID = /^[1-9][0-9]{0,18}$/;
const CANONICAL_ROW_NO = /^[1-9][0-9]{0,8}$/;
const SOURCE_HASH = /^[0-9a-f]{64}$/;
const CANONICAL_PURPOSE = /^[A-Za-z0-9._-]{1,64}$/;

function manifestError(message) {
  const error = new Error(message);
  error.code = "invalid_manifest";
  return error;
}

function canonicalId(value) {
  if (typeof value !== "string" || !CANONICAL_ID.test(value)) throw manifestError("invalid id")
  return value
}

function canonicalRemark(value) {
  if (typeof value !== "string") throw manifestError("remark must be a string")
  if (value.length === 0) return ""
  if (/[\r\n\0]/.test(value)) throw manifestError("remark must be single line")
  if (value !== value.trim()) throw manifestError("remark must not have edge whitespace")
  if ([...value].length > MAX_REMARK_CHARS) throw manifestError("remark too long")
  return value
}

/**
 * 严格校验并规范化备注修复清单，返回规范文本与摘要（与服务端同一口径）。
 * 规则：单一账本 + 用途 + 精确选集；缺失 remark 字段直接拒绝（空字符串表示明确清空）。
 */
export function canonicalManifest({ ledgerId, purpose, rows }) {
  canonicalId(ledgerId)
  if (typeof purpose !== "string" || !CANONICAL_PURPOSE.test(purpose)) throw manifestError("invalid purpose")
  if (!Array.isArray(rows) || rows.length === 0 || rows.length > MAX_REMARK_ROWS) throw manifestError("invalid rows")
  const seenRows = new Set()
  const seenBills = new Set()
  const normalized = rows.map((row) => {
    if (!row || typeof row !== "object" || Array.isArray(row)) throw manifestError("invalid row")
    const keys = Object.keys(row)
    for (const key of keys) {
      if (!["batchId", "rowNo", "billId", "sourceRefHash", "remark"].includes(key)) throw manifestError("unknown field")
    }
    const batchId = canonicalId(row.batchId)
    if (!Number.isInteger(row.rowNo) || !CANONICAL_ROW_NO.test(String(row.rowNo))) throw manifestError("invalid rowNo")
    const rowNo = row.rowNo
    const billId = canonicalId(row.billId)
    if (typeof row.sourceRefHash !== "string" || !SOURCE_HASH.test(row.sourceRefHash)) throw manifestError("invalid hash")
    if (!Object.prototype.hasOwnProperty.call(row, "remark")) throw manifestError("remark missing")
    const remark = canonicalRemark(row.remark)
    const rowKey = `${batchId}|${rowNo}`
    if (seenRows.has(rowKey) || seenBills.has(billId)) throw manifestError("duplicate row")
    seenRows.add(rowKey)
    seenBills.add(billId)
    return { batchId, rowNo, billId, sourceRefHash: row.sourceRefHash, remark }
  })
  normalized.sort((a, b) => {
    const left = BigInt(a.batchId)
    const right = BigInt(b.batchId)
    if (left !== right) return left < right ? -1 : 1
    return a.rowNo - b.rowNo
  })
  const lines = [`v1|remark-repair|${ledgerId}|${purpose}`]
  for (const row of normalized) {
    const value = row.remark.length === 0
      ? "E"
      : `R${new TextEncoder().encode(row.remark).length}:${row.remark}`
    lines.push(`${row.batchId}|${row.rowNo}|${row.billId}|${row.sourceRefHash}|${value}`)
  }
  return { ledgerId, purpose, rows: normalized, canonical: lines.join("\n") + "\n" }
}

export async function manifestSha256(canonical) {
  return sha256(new TextEncoder().encode(canonical))
}

export function buildRemarkRepairUrl(origin, ledgerId) {
  const base = String(origin).replace(/\/+$/, "")
  return `${base}${REMARK_REPAIR_PATH}?ledgerId=${encodeURIComponent(ledgerId)}`
}

function minimalReceipt(body) {
  if (!body || typeof body !== "object") return null
  const rows = Array.isArray(body.rows)
    ? body.rows
        .filter((row) => row && typeof row === "object")
        .map((row) => ({
          batchId: String(row.batchId ?? ""),
          rowNo: Number(row.rowNo),
          status: String(row.status ?? ""),
          reason: row.reason == null ? undefined : String(row.reason),
        }))
    : []
  return {
    ledgerId: body.ledgerId == null ? undefined : String(body.ledgerId),
    purpose: body.purpose == null ? undefined : String(body.purpose),
    manifestSha256: body.manifestSha256 == null ? undefined : String(body.manifestSha256),
    total: Number(body.total ?? 0),
    changed: Number(body.changed ?? 0),
    skipped: Number(body.skipped ?? 0),
    conflicts: Number(body.conflicts ?? 0),
    rows,
  }
}

/**
 * 投递已批准清单到固定同源专用入口；只回计数与行号/状态，不回备注内容。
 */
export async function repairBillRemarks({
  origin,
  authorization,
  ledgerId,
  purpose,
  rows,
  fetchImpl = globalThis.fetch,
  signal,
}) {
  if (typeof authorization !== "string" || !/^Bearer\s+\S+$/.test(authorization)) {
    return { kind: "rejected", error: "auth_unavailable", message: "当前 bitledger 连接缺少可用 Authorization" }
  }
  if (!validLedgerId(ledgerId)) {
    return { kind: "rejected", error: "invalid_ledger_id", message: "ledgerId 必须是十进制字符串" }
  }
  let manifest
  try {
    manifest = canonicalManifest({ ledgerId: ledgerId.trim(), purpose, rows })
  } catch (error) {
    return { kind: "rejected", error: "invalid_manifest", message: String(error?.message || "清单不合法") }
  }
  const digest = await manifestSha256(manifest.canonical)
  const payload = {
    purpose: manifest.purpose,
    manifestSha256: digest,
    rows: manifest.rows.map((row) => ({
      batchId: row.batchId,
      rowNo: row.rowNo,
      billId: row.billId,
      sourceRefHash: row.sourceRefHash,
      remark: row.remark,
    })),
  }
  let response
  try {
    response = await fetchImpl(buildRemarkRepairUrl(origin, manifest.ledgerId), {
      method: "POST",
      headers: {
        Authorization: authorization,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(payload),
      redirect: "error",
      signal,
    })
  } catch (error) {
    const aborted = error && (error.name === "AbortError" || error.code === "ABORT_ERR")
    return { kind: aborted ? "aborted" : "unknown", message: aborted ? "请求已取消" : "网络结果不确定" }
  }

  let text
  try {
    text = await response.text()
  } catch {
    return { kind: "unknown", message: "响应读取失败，结果不确定" }
  }
  let body
  try {
    body = JSON.parse(text)
  } catch {
    if (!response.ok && response.status >= 500) {
      return { kind: "unknown", message: "服务端异常且响应不可解析，结果不确定" }
    }
    return response.ok
      ? { kind: "unknown", message: "响应不是合法 JSON，结果不确定" }
      : { kind: "rejected", error: "http_error", status: response.status, message: "服务端返回非 JSON 错误" }
  }
  if (response.ok) {
    const receipt = minimalReceipt(body)
    return receipt
      ? { kind: "ok", receipt }
      : { kind: "unknown", message: "响应缺少稳定回执，结果不确定" }
  }
  if (body && body.error === "result_unknown") {
    return { kind: "unknown", message: body.message || "执行结果不确定" }
  }
  if (response.status >= 500) {
    return { kind: "unknown", message: "服务端异常，结果不确定" }
  }
  return {
    kind: "rejected",
    status: response.status,
    error: typeof body.error === "string" ? body.error : "http_error",
    code: body.code,
    message: typeof body.message === "string" ? body.message
      : (typeof body.error === "string" ? body.error : "请求被拒绝"),
  }
}

function minimalBatch(body, requestKey) {
  if (!body || typeof body !== "object" || body.status !== "ok") return null;
  if (typeof body.batchId !== "string" && typeof body.batchId !== "number") return null;
  return {
    batchId: String(body.batchId),
    ledgerId: body.ledgerId == null ? undefined : String(body.ledgerId),
    sourceType: body.sourceType,
    sourceAccountAlias: body.sourceAccountAlias,
    version: body.version,
    contentHash: body.contentHash,
    totalRows: body.totalRows,
    readyRows: body.readyRows,
    pendingRows: body.pendingRows,
    excludedRows: body.excludedRows,
    expiresTime: body.expiresTime,
    requestKey,
  };
}

export async function uploadBillBatch({
  origin,
  authorization,
  bytes,
  filename,
  ledgerId,
  sourceAccountAlias,
  requestKey,
  fetchImpl = globalThis.fetch,
  signal,
}) {
  if (!(bytes instanceof Uint8Array) || bytes.byteLength === 0) {
    return { kind: "rejected", error: "file_empty", message: "文件为空" };
  }
  if (bytes.byteLength > MAX_PDF_BYTES) {
    return { kind: "rejected", error: "file_too_large", message: "文件超过 5MiB" };
  }
  if (!isPdfBytes(bytes) && bytes.byteLength > MAX_UPLOAD_BYTES) {
    return { kind: "rejected", error: "file_too_large", message: "非 PDF 文件超过 1MiB" };
  }
  if (!validLedgerId(ledgerId)) {
    return { kind: "rejected", error: "invalid_ledger_id", message: "ledgerId 必须是十进制字符串" };
  }
  if (!validAlias(sourceAccountAlias)) {
    return { kind: "rejected", error: "invalid_source_alias", message: "sourceAccountAlias 不能为空且不超过 64 字符" };
  }
  if (!validRequestKey(requestKey)) {
    return { kind: "rejected", error: "invalid_request_key", message: "requestKey 长度须为 1~64" };
  }
  if (typeof authorization !== "string" || !/^Bearer\s+\S+$/.test(authorization)) {
    return { kind: "rejected", error: "auth_unavailable", message: "当前 bitledger 连接缺少可用 Authorization" };
  }
  const url = buildUploadUrl(origin, ledgerId.trim(), sourceAccountAlias.trim(), requestKey.trim());
  let response;
  try {
    response = await fetchImpl(url, {
      method: "POST",
      headers: {
        Authorization: authorization,
        "Content-Type": "application/octet-stream",
        "X-Bill-Filename": encodeURIComponent(filename || "upload"),
      },
      body: bytes,
      redirect: "error",
      signal,
    });
  } catch (error) {
    const aborted = error && (error.name === "AbortError" || error.code === "ABORT_ERR");
    return {
      kind: aborted ? "aborted" : "unknown",
      requestKey: requestKey.trim(),
      message: aborted ? "请求已取消" : "网络结果不确定",
    };
  }

  let text;
  try {
    text = await response.text();
  } catch {
    return { kind: "unknown", requestKey: requestKey.trim(), message: "响应读取失败，结果不确定" };
  }
  let body;
  try {
    body = JSON.parse(text);
  } catch {
    if (!response.ok && response.status >= 500) {
      return { kind: "unknown", requestKey: requestKey.trim(), message: "服务端异常且响应不可解析，结果不确定" };
    }
    return response.ok
      ? { kind: "unknown", requestKey: requestKey.trim(), message: "响应不是合法 JSON，结果不确定" }
      : { kind: "rejected", error: "http_error", status: response.status, message: "服务端返回非 JSON 错误" };
  }
  if (response.ok) {
    const batch = minimalBatch(body, requestKey.trim());
    return batch
      ? { kind: "ok", batch }
      : { kind: "unknown", requestKey: requestKey.trim(), message: "响应缺少稳定批次信息，结果不确定" };
  }
  if (body && body.error === "result_unknown") {
    return { kind: "unknown", requestKey: requestKey.trim(), message: body.message || "上传结果不确定" };
  }
  if (response.status >= 500) {
    return { kind: "unknown", requestKey: requestKey.trim(), message: "服务端异常，结果不确定" };
  }
  return {
    kind: "rejected",
    status: response.status,
    error: typeof body.error === "string" ? body.error : "http_error",
    code: body.code,
    message: typeof body.message === "string" ? body.message
      : (typeof body.error === "string" ? body.error : "上传被拒绝"),
  };
}

// ---------------------------------------------------------------------------
// MCP Streamable HTTP client + apply plan freeze
// ---------------------------------------------------------------------------

function parseMcpMessages(text) {
  const value = String(text || "").trim();
  if (!value) return [];
  if (value.startsWith("{")) {
    try {
      return [JSON.parse(value)];
    } catch {
      return [];
    }
  }
  const messages = [];
  for (const block of value.split(/\r?\n\r?\n/)) {
    const data = block.split(/\r?\n/)
      .filter((line) => line.startsWith("data:"))
      .map((line) => line.slice(5).trim())
      .join("\n");
    if (!data) continue;
    try {
      messages.push(JSON.parse(data));
    } catch {
      // Ignore malformed SSE frames; a later frame may carry the response.
    }
  }
  return messages;
}

async function mcpPost({ mcpUrl, authorization, payload, fetchImpl, signal }) {
  const response = await fetchImpl(mcpUrl, {
    method: "POST",
    headers: {
      Authorization: authorization,
      "Content-Type": "application/json",
      Accept: "application/json, text/event-stream",
    },
    body: JSON.stringify(payload),
    redirect: "error",
    signal,
  });
  const text = await response.text();
  return { response, messages: parseMcpMessages(text) };
}

/**
 * 调用现有 MCP 工具（stateless Streamable HTTP）。只做协议转发，不新增服务端金融 API。
 * 返回工具文本 JSON；错误只回传安全的 message/code，不拼接 Token/Authorization。
 */
export async function callMcpTool({
  mcpUrl,
  authorization,
  name,
  arguments: args,
  fetchImpl = globalThis.fetch,
  signal,
}) {
  if (typeof mcpUrl !== "string" || !mcpUrl) {
    return { kind: "rejected", error: "mcp_url_unavailable", message: "当前连接没有可用 MCP 端点" }
  }
  if (typeof authorization !== "string" || !/^Bearer\s+\S+$/.test(authorization)) {
    return { kind: "rejected", error: "auth_unavailable", message: "当前连接缺少可用 Authorization" }
  }
  if (typeof name !== "string" || !name) {
    return { kind: "rejected", error: "invalid_tool", message: "工具名不能为空" }
  }
  try {
    const init = await mcpPost({
      mcpUrl,
      authorization,
      payload: {
        jsonrpc: "2.0",
        id: 1,
        method: "initialize",
        params: {
          protocolVersion: "2024-11-05",
          capabilities: {},
          clientInfo: { name: "bitledger-bill-import", version: "1.0" },
        },
      },
      fetchImpl,
      signal,
    })
    const initReply = init.messages.find((m) => m && m.id === 1)
    if (!initReply || initReply.error) {
      return {
        kind: "rejected",
        error: "mcp_initialize_failed",
        message: initReply?.error?.message || `MCP 初始化失败（HTTP ${init.response.status}）`,
      }
    }
    await mcpPost({
      mcpUrl,
      authorization,
      payload: { jsonrpc: "2.0", method: "notifications/initialized" },
      fetchImpl,
      signal,
    }).catch(() => null)

    const call = await mcpPost({
      mcpUrl,
      authorization,
      payload: {
        jsonrpc: "2.0",
        id: 2,
        method: "tools/call",
        params: { name, arguments: args },
      },
      fetchImpl,
      signal,
    })
    const reply = call.messages.find((m) => m && m.id === 2)
    if (!reply) {
      return {
        kind: "rejected",
        error: "mcp_reply_missing",
        message: `MCP 工具响应缺失（HTTP ${call.response.status}）`,
      }
    }
    if (reply.error) {
      return {
        kind: "rejected",
        error: "mcp_tool_error",
        code: reply.error.code,
        message: typeof reply.error.message === "string" ? reply.error.message : "MCP 工具调用失败",
      }
    }
    const result = reply.result || {}
    if (result.isError) {
      const text = Array.isArray(result.content)
        ? result.content.find((item) => item && item.type === "text")?.text
        : ""
      return {
        kind: "rejected",
        error: "mcp_tool_error",
        message: typeof text === "string" && text ? text : "MCP 工具返回错误",
      }
    }
    const text = Array.isArray(result.content)
      ? result.content.find((item) => item && item.type === "text")?.text
      : null
    if (typeof text === "string" && text) {
      try {
        return { kind: "ok", value: JSON.parse(text) }
      } catch {
        return { kind: "rejected", error: "mcp_reply_invalid", message: "MCP 工具返回不是合法 JSON" }
      }
    }
    if (result.structuredContent && typeof result.structuredContent === "object") {
      return { kind: "ok", value: result.structuredContent }
    }
    return { kind: "rejected", error: "mcp_reply_invalid", message: "MCP 工具返回缺少文本结果" }
  } catch (error) {
    const aborted = error && (error.name === "AbortError" || error.code === "ABORT_ERR")
    return {
      kind: aborted ? "aborted" : "unknown",
      error: aborted ? "aborted" : "mcp_result_unknown",
      message: aborted ? "MCP 调用已取消" : "MCP 调用网络结果不确定",
    }
  }
}

function cents(value) {
  const text = String(value ?? "0")
  if (!/^-?\d+(?:\.\d{1,2})?$/.test(text)) return 0
  const negative = text.startsWith("-")
  const [whole, fraction = ""] = text.replace("-", "").split(".")
  const amount = Number(whole) * 100 + Number((fraction + "00").slice(0, 2))
  return negative ? -amount : amount
}

function money(value) {
  const amount = Number(value || 0)
  return (amount / 100).toFixed(2)
}

export async function buildApplyRequestKeyAsync(batchId, version, contentHash) {
  const digest = await sha256(new TextEncoder().encode(`${batchId}|${version}|${contentHash}`))
  return `plugin-${digest.slice(0, 57)}`
}

/**
 * 从 preview_bill_batch 的实际行冻结可写选集。只接受 ready 且未入账、已有分类/钱包的行；
 * 金额/方向只取 preview，不接受调用方覆盖。
 */
export function freezeApplyPlan(preview, walletNames = {}, categoryNames = {}, maxDetail = 50, externalRows = [], walletRows = []) {
  const rows = Array.isArray(preview?.rows) ? preview.rows : []
  if (!Array.isArray(externalRows)) throw new Error("externalExpenseRows must be an array")
  if (!Array.isArray(walletRows)) throw new Error("confirmedWalletRows must be an array")
  const seenExternal = new Set()
  const externalSelected = externalRows.map((input) => {
    const rowNo = Number(input?.rowNo)
    const categoryId = input?.categoryId == null ? "" : String(input.categoryId)
    const walletId = input?.walletId == null ? "" : String(input.walletId)
    if (!Number.isInteger(rowNo) || rowNo < 1 || !categoryId || !walletId || seenExternal.has(rowNo)) {
      throw new Error("invalid externalExpenseRows item")
    }
    const row = rows.find((candidate) => Number(candidate?.rowNo) === rowNo)
    if (!row || row.status !== 0 || row.billId != null
        || row.reasonCode !== "EXTERNAL_PAYMENT_CONFIRM"
        || row.amount == null || Number(row.direction) !== 1) {
      throw new Error("externalExpenseRow is not eligible")
    }
    if ((row.categoryId != null && String(row.categoryId) !== categoryId)
        || (row.walletId != null && String(row.walletId) !== walletId)) {
      throw new Error("externalExpenseRow mapping changed")
    }
    seenExternal.add(rowNo)
    return {
      rowNo,
      amount: String(row.amount),
      direction: Number(row.direction),
      categoryId,
      walletId,
      categoryName: categoryNames[categoryId] || undefined,
      walletName: walletNames[walletId] || undefined,
      warningText: row.warningText == null ? undefined : String(row.warningText),
      summary: row.summary == null ? undefined : String(row.summary),
      reasonCode: row.reasonCode == null ? undefined : String(row.reasonCode),
      externalExpense: true,
    }
  }).sort((a, b) => a.rowNo - b.rowNo)
  const seenWallet = new Set()
  const walletSelected = walletRows.map((input) => {
    const rowNo = Number(input?.rowNo)
    const categoryId = input?.categoryId == null ? "" : String(input.categoryId)
    const walletId = input?.walletId == null ? "" : String(input.walletId)
    if (!Number.isInteger(rowNo) || rowNo < 1 || !categoryId || !walletId
        || seenExternal.has(rowNo) || seenWallet.has(rowNo)) {
      throw new Error("invalid confirmedWalletRows item")
    }
    const row = rows.find((candidate) => Number(candidate?.rowNo) === rowNo)
    if (!row || row.status !== 1 || row.billId != null
        || row.amount == null || Number(row.direction) !== 1
        || !String(row.warningText ?? "").includes("多个钱包")) {
      throw new Error("confirmedWalletRow is not an ambiguous ready row")
    }
    if ((row.categoryId != null && String(row.categoryId) !== categoryId)
        || (row.walletId != null && String(row.walletId) !== walletId)) {
      throw new Error("confirmedWalletRow mapping changed")
    }
    seenWallet.add(rowNo)
    return {
      rowNo,
      amount: String(row.amount),
      direction: Number(row.direction),
      categoryId,
      walletId,
      categoryName: categoryNames[categoryId] || undefined,
      walletName: walletNames[walletId] || undefined,
      warningText: row.warningText == null ? undefined : String(row.warningText),
      summary: row.summary == null ? undefined : String(row.summary),
      reasonCode: row.reasonCode == null ? undefined : String(row.reasonCode),
      walletConfirmed: true,
    }
  }).sort((a, b) => a.rowNo - b.rowNo)
  const selected = rows
    .filter((row) => row && row.status === 1 && row.billId == null
      && row.rowNo != null && row.amount != null && row.categoryId != null && row.walletId != null
      && !seenExternal.has(Number(row.rowNo)) && !seenWallet.has(Number(row.rowNo)))
    .map((row) => ({
      rowNo: Number(row.rowNo),
      amount: String(row.amount),
      direction: Number(row.direction),
      categoryId: String(row.categoryId),
      walletId: String(row.walletId),
      categoryName: categoryNames[String(row.categoryId)] || undefined,
      walletName: walletNames[String(row.walletId)] || undefined,
      warningText: row.warningText == null ? undefined : String(row.warningText),
      summary: row.summary == null ? undefined : String(row.summary),
      reasonCode: row.reasonCode == null ? undefined : String(row.reasonCode),
    }))
  const allRows = [...selected, ...externalSelected, ...walletSelected].sort((a, b) => a.rowNo - b.rowNo)
  let income = 0
  let expense = 0
  for (const row of allRows) {
    const value = cents(row.amount)
    if (row.direction === 2) income += value
    else if (row.direction === 1) expense += value
  }
  return {
    batchId: String(preview?.batchId ?? preview?.id ?? ""),
    ledgerId: preview?.ledgerId == null ? undefined : String(preview.ledgerId),
    version: Number(preview?.version),
    contentHash: String(preview?.contentHash ?? ""),
    submittedCount: allRows.length,
    incomeAmount: money(income),
    expenseAmount: money(expense),
    rows: allRows.slice(0, maxDetail),
    rowsTruncated: allRows.length > maxDetail,
    allRows,
    externalRows: externalSelected,
    walletRows: walletSelected,
  }
}

export function sameApplyPlan(frozen, preview, walletNames = {}, categoryNames = {}, maxDetail = 50, externalRows = [], walletRows = []) {
  if (!frozen || !preview) return false
  let next
  try {
    next = freezeApplyPlan(preview, walletNames, categoryNames, maxDetail, externalRows, walletRows)
  } catch {
    return false
  }
  if (String(frozen.batchId) !== next.batchId
      || String(frozen.ledgerId ?? "") !== String(next.ledgerId ?? "")
      || Number(frozen.version) !== next.version
      || String(frozen.contentHash) !== next.contentHash
      || Number(frozen.submittedCount) !== next.submittedCount
      || frozen.expenseAmount !== next.expenseAmount
      || frozen.incomeAmount !== next.incomeAmount
      || frozen.rows.length !== next.rows.length
      || (frozen.externalRows || []).length !== next.externalRows.length
      || (frozen.walletRows || []).length !== next.walletRows.length) {
    return false
  }
  for (let i = 0; i < frozen.rows.length; i++) {
    const a = frozen.rows[i]
    const b = next.rows[i]
    if (a.rowNo !== b.rowNo || a.amount !== b.amount || a.direction !== b.direction
        || a.categoryId !== b.categoryId || a.walletId !== b.walletId
        || Boolean(a.externalExpense) !== Boolean(b.externalExpense)
        || Boolean(a.walletConfirmed) !== Boolean(b.walletConfirmed)
        || String(a.summary ?? "") !== String(b.summary ?? "")
        || String(a.reasonCode ?? "") !== String(b.reasonCode ?? "")
        || String(a.warningText ?? "") !== String(b.warningText ?? "")) {
      return false
    }
  }
  for (let i = 0; i < (frozen.externalRows || []).length; i++) {
    const a = frozen.externalRows[i]
    const b = next.externalRows[i]
    if (a.rowNo !== b.rowNo || a.categoryId !== b.categoryId || a.walletId !== b.walletId) {
      return false
    }
  }
  for (let i = 0; i < (frozen.walletRows || []).length; i++) {
    const a = frozen.walletRows[i]
    const b = next.walletRows[i]
    if (a.rowNo !== b.rowNo || a.categoryId !== b.categoryId || a.walletId !== b.walletId) {
      return false
    }
  }
  return true
}
