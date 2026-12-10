import test from "node:test"
import assert from "node:assert/strict"
import {
  buildApplyRequestKeyAsync,
  buildRequestKey,
  buildUploadUrl,
  callMcpTool,
  captureConnection,
  freezeApplyPlan,
  isPdfBytes,
  releaseApplyLock,
  resolveAuthorization,
  resolveConnection,
  resolveMcpUrl,
  sameApplyPlan,
  tryAcquireApplyLock,
  uploadBillBatch,
} from "./core.mjs"

const ORIGIN = "http://127.0.0.1:45678"

test("stable request key is deterministic and scoped by ledger/alias", async () => {
  const bytes = new TextEncoder().encode("synthetic,row\n")
  const a = await buildRequestKey(bytes, "9007199254740993", "合成账户")
  const b = await buildRequestKey(bytes, "9007199254740993", "合成账户")
  const c = await buildRequestKey(bytes, "9007199254740993", "另一个账户")
  assert.equal(a, b)
  assert.notEqual(a, c)
  assert.match(a, /^[0-9a-f]{64}$/)
})

test("authorization accepts literal and {env:NAME}, fails closed otherwise", () => {
  assert.equal(resolveAuthorization({ Authorization: "Bearer literal-token" }, {}), "Bearer literal-token")
  assert.equal(resolveAuthorization({ authorization: "Bearer {env:SYN}" }, { SYN: "env-token" }), "Bearer env-token")
  assert.equal(resolveAuthorization({ Authorization: "{env:SYN}" }, { SYN: "Bearer full" }), "Bearer full")
  assert.equal(resolveAuthorization({ Authorization: "Bearer {env:MISSING}" }, {}), null)
  assert.equal(resolveAuthorization({ Authorization: "Basic abc" }, {}), null)
  assert.equal(resolveAuthorization({}, {}), null)
})

test("connection requires same origin and usable bearer", () => {
  const config = {
    type: "remote",
    url: "http://127.0.0.1:45678/mcp",
    headers: { Authorization: "Bearer {env:SYN}" },
  }
  assert.equal(resolveConnection(config, ORIGIN, { SYN: "x" }).authorization, "Bearer x")
  assert.equal(resolveConnection(config, "http://127.0.0.1:45679", { SYN: "x" }), null)
  assert.equal(resolveConnection({ ...config, disabled: true }, ORIGIN, { SYN: "x" }), null)
  assert.equal(resolveConnection({ ...config, headers: {} }, ORIGIN, { SYN: "x" }), null)
  assert.equal(resolveConnection({ ...config, type: "local" }, ORIGIN, { SYN: "x" }), null)
})

test("connection capture keeps only authorization and drops disabled connections", () => {
  const config = {
    type: "remote",
    url: "http://127.0.0.1:45678/mcp",
    disabled: false,
    headers: { Authorization: "Bearer {env:SYN}", "X-Other": "drop-me" },
  }
  const captured = captureConnection(config)
  assert.deepEqual(Object.keys(captured.headers), ["Authorization"])
  assert.equal(captured.disabled, undefined)
  assert.equal(resolveConnection(captured, ORIGIN, { SYN: "x" }).authorization, "Bearer x")
  assert.equal(captureConnection({ ...config, disabled: true }), null)
  assert.equal(captureConnection({ ...config, headers: { "X-Other": "no-auth" } }), null)
  assert.equal(captureConnection({ ...config, type: "local" }), null)
})

test("upload sends exact bytes/auth/query and returns only minimal batch", async () => {
  const bytes = new Uint8Array([1, 2, 3, 4])
  let captured
  const fakeFetch = async (url, init) => {
    captured = { url, init, headers: new Headers(init.headers) }
    return new Response(JSON.stringify({
      status: "ok",
      batchId: "9007199254740995",
      ledgerId: "9007199254740993",
      version: 1,
      contentHash: "abc",
      totalRows: 2,
      readyRows: 0,
      pendingRows: 2,
      excludedRows: 0,
      incomeAmount: "SHOULD_NOT_SURFACE",
      rows: [{ source: "SHOULD_NOT_SURFACE" }],
    }), { status: 200, headers: { "Content-Type": "application/json" } })
  }
  const result = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer synthetic",
    bytes,
    filename: "支付宝合成.csv",
    ledgerId: "9007199254740993",
    sourceAccountAlias: "合成账户",
    requestKey: "0123456789abcdef",
    fetchImpl: fakeFetch,
  })
  assert.equal(result.kind, "ok")
  assert.equal(result.batch.batchId, "9007199254740995")
  assert.equal(result.batch.ledgerId, "9007199254740993")
  assert.equal(result.batch.incomeAmount, undefined)
  assert.equal(result.batch.rows, undefined)
  assert.equal(captured.init.method, "POST")
  assert.equal(captured.init.redirect, "error")
  assert.equal(captured.init.headers.Authorization, "Bearer synthetic")
  assert.equal(captured.init.headers["X-Bill-Filename"], encodeURIComponent("支付宝合成.csv"))
  assert.equal(captured.headers.get("X-Bill-Filename"), encodeURIComponent("支付宝合成.csv"))
  assert.deepEqual(Array.from(captured.init.body), [1, 2, 3, 4])
  assert.match(captured.url, /ledgerId=9007199254740993/)
  assert.match(captured.url, /requestKey=0123456789abcdef/)
})

test("rejections and unknown results never echo token or batch content", async () => {
  const bytes = new Uint8Array([1])
  const rejected = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer secret-value",
    bytes,
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "key-1",
    fetchImpl: async () => new Response(JSON.stringify({ status: "error", error: "scope_forbidden", message: "denied" }), { status: 403 }),
  })
  assert.equal(rejected.kind, "rejected")
  assert.equal(rejected.error, "scope_forbidden")
  assert.equal(JSON.stringify(rejected).includes("secret-value"), false)

  const unknown = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer secret-value",
    bytes,
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "key-1",
    fetchImpl: async () => {
      throw new Error("network reset")
    },
  })
  assert.equal(unknown.kind, "unknown")
  assert.equal(unknown.requestKey, "key-1")
  assert.equal(JSON.stringify(unknown).includes("secret-value"), false)

  const uncertain = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer secret-value",
    bytes,
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "key-1",
    fetchImpl: async () => new Response(JSON.stringify({ status: "unknown", error: "result_unknown", message: "maybe" }), { status: 409 }),
  })
  assert.equal(uncertain.kind, "unknown")
  assert.equal(JSON.stringify(uncertain).includes("secret-value"), false)
})

test("server 5xx non-JSON is unknown and keeps requestKey", async () => {
  const result = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer secret-value",
    bytes: new Uint8Array([1]),
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "recover-key-1",
    fetchImpl: async () => new Response("<html>bad gateway</html>", { status: 502 }),
  })
  assert.equal(result.kind, "unknown")
  assert.equal(result.requestKey, "recover-key-1")
  assert.equal(JSON.stringify(result).includes("secret-value"), false)
})

test("4xx non-JSON stays rejected", async () => {
  const result = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer x",
    bytes: new Uint8Array([1]),
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "rejected-key-1",
    fetchImpl: async () => new Response("<html>forbidden</html>", { status: 403 }),
  })
  assert.equal(result.kind, "rejected")
  assert.equal(result.status, 403)
})

test("client-side byte and string guards fail before fetch", async () => {
  const tooLarge = new Uint8Array(1024 * 1024 + 1)
  let called = false
  const fakeFetch = async () => {
    called = true
    return new Response("{}", { status: 200 })
  }
  const result = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer x",
    bytes: tooLarge,
    filename: "a.csv",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "k",
    fetchImpl: fakeFetch,
  })
  assert.equal(result.kind, "rejected")
  assert.equal(result.error, "file_too_large")
  assert.equal(called, false)

  const badId = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer x",
    bytes: new Uint8Array([1]),
    filename: "a.csv",
    ledgerId: "1.5",
    sourceAccountAlias: "账户",
    requestKey: "k",
    fetchImpl: fakeFetch,
  })
  assert.equal(badId.kind, "rejected")
  assert.equal(badId.error, "invalid_ledger_id")
})

test("PDF magic allows 5MiB while non-PDF stays at 1MiB", async () => {
  const pdf = new Uint8Array(5 * 1024 * 1024)
  pdf.set([0x25, 0x50, 0x44, 0x46, 0x2d])
  assert.equal(isPdfBytes(pdf), true)
  const result = await uploadBillBatch({
    origin: ORIGIN,
    authorization: "Bearer x",
    bytes: pdf,
    filename: "pufa.pdf",
    ledgerId: "1",
    sourceAccountAlias: "账户",
    requestKey: "pdf-key",
    fetchImpl: async () => new Response(JSON.stringify({
      status: "ok", batchId: "2", ledgerId: "1", version: 1, contentHash: "abc",
    }), { status: 200 }),
  })
  assert.equal(result.kind, "ok")
})

test("MCP same-origin endpoint and tool call parse SSE without leaking token", async () => {
  const config = {
    type: "remote",
    url: "http://127.0.0.1:45678/mcp",
    headers: { Authorization: "Bearer synthetic-secret" },
  }
  assert.equal(resolveMcpUrl(config, ORIGIN), "http://127.0.0.1:45678/mcp")
  assert.equal(resolveMcpUrl(config, "http://127.0.0.1:45679"), null)

  const calls = []
  const fakeFetch = async (url, init) => {
    const body = JSON.parse(init.body)
    calls.push({ url, body, authorization: init.headers.Authorization })
    if (body.method === "initialize") {
      return new Response("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2024-11-05\"}}\n\n", {
        status: 200,
        headers: { "Content-Type": "text/event-stream" },
      })
    }
    if (body.method === "tools/call") {
      return new Response(JSON.stringify({
        jsonrpc: "2.0",
        id: 2,
        result: { content: [{ type: "text", text: "{\"batchId\":\"9\",\"submittedCount\":1}" }] },
      }), { status: 200, headers: { "Content-Type": "application/json" } })
    }
    return new Response("", { status: 202 })
  }
  const reply = await callMcpTool({
    mcpUrl: "http://127.0.0.1:45678/mcp",
    authorization: "Bearer synthetic-secret",
    name: "apply_bill_import",
    arguments: { batchId: "9" },
    fetchImpl: fakeFetch,
  })
  assert.equal(reply.kind, "ok")
  assert.equal(reply.value.batchId, "9")
  assert.equal(calls.length, 3)
  assert.equal(calls[0].authorization, "Bearer synthetic-secret")
  assert.equal(JSON.stringify(reply).includes("synthetic-secret"), false)
})

test("apply plan freezes actual ready rows and detects financial changes", () => {
  const preview = {
    batchId: "9",
    ledgerId: "1",
    version: 3,
    contentHash: "abc",
    rows: [
      { rowNo: 1, status: 1, billId: null, amount: "17.10", direction: 1, categoryId: "11", walletId: "21", warningText: "同额弱告警" },
      { rowNo: 2, status: 1, billId: null, amount: "188.50", direction: 1, categoryId: "11", walletId: "21" },
      { rowNo: 3, status: 1, billId: "999", amount: "100.00", direction: 1, categoryId: "11", walletId: "21" },
      { rowNo: 4, status: 0, amount: "50.00", direction: 1 },
    ],
  }
  const frozen = freezeApplyPlan(preview, { 21: "H5 钱包" }, { 11: "生活缴费" }, 50)
  assert.equal(frozen.submittedCount, 2)
  assert.equal(frozen.expenseAmount, "205.60")
  assert.equal(frozen.rows[0].walletName, "H5 钱包")
  assert.equal(frozen.rows[0].categoryName, "生活缴费")
  assert.equal(sameApplyPlan(frozen, preview, { 21: "H5 钱包" }, { 11: "生活缴费" }, 50), true)

  const changedAmount = JSON.parse(JSON.stringify(preview))
  changedAmount.rows[0].amount = "17.11"
  assert.equal(sameApplyPlan(frozen, changedAmount, { 21: "H5 钱包" }, { 11: "生活缴费" }, 50), false)

  const changedWarning = JSON.parse(JSON.stringify(preview))
  changedWarning.rows[0].warningText = ""
  assert.equal(sameApplyPlan(frozen, changedWarning, { 21: "H5 钱包" }, { 11: "生活缴费" }, 50), false)
})

test("apply plan only adds explicitly confirmed external-expense transfer rows", () => {
  const preview = {
    batchId: "9",
    ledgerId: "1",
    version: 4,
    contentHash: "ext",
    rows: [
      { rowNo: 1, status: 1, billId: null, amount: "17.10", direction: 1, categoryId: "11", walletId: "21" },
      { rowNo: 2, status: 0, billId: null, amount: "188.50", direction: 1, reasonCode: "EXTERNAL_PAYMENT_CONFIRM" },
      { rowNo: 3, status: 0, billId: null, amount: "100.00", direction: 1, reasonCode: "SPECIAL_TYPE" },
    ],
  }
  const base = freezeApplyPlan(preview, { 21: "微信零钱" }, { 11: "维修" }, 50)
  assert.equal(base.submittedCount, 1)
  assert.equal(base.externalRows.length, 0)

  const explicit = [{ rowNo: 2, categoryId: "11", walletId: "21" }]
  const frozen = freezeApplyPlan(preview, { 21: "微信零钱" }, { 11: "维修" }, 50, explicit)
  assert.equal(frozen.submittedCount, 2)
  assert.equal(frozen.expenseAmount, "205.60")
  assert.equal(frozen.externalRows.length, 1)
  assert.equal(frozen.externalRows[0].externalExpense, true)
  assert.equal(frozen.externalRows[0].walletName, "微信零钱")
  assert.equal(sameApplyPlan(frozen, preview, { 21: "微信零钱" }, { 11: "维修" }, 50, explicit), true)

  assert.throws(() => freezeApplyPlan(preview, {}, {}, 50, [{ rowNo: 3, categoryId: "11", walletId: "21" }]))
  assert.throws(() => freezeApplyPlan(preview, {}, {}, 50, [{ rowNo: 1, categoryId: "11", walletId: "21" }]))
  const changed = JSON.parse(JSON.stringify(preview))
  changed.rows[1].amount = "188.51"
  assert.equal(sameApplyPlan(frozen, changed, { 21: "微信零钱" }, { 11: "维修" }, 50, explicit), false)
})

test("apply plan confirms a selected wallet for an ambiguous ready row", () => {
  const preview = {
    batchId: "10",
    ledgerId: "1",
    version: 5,
    contentHash: "wallet",
    rows: [
      { rowNo: 1, status: 1, billId: null, amount: "100.00", direction: 1, categoryId: "11", walletId: "21", warningText: "同一资金轨道存在多个钱包，缺少账户—钱包可信映射，提交将待核" },
      { rowNo: 2, status: 1, billId: null, amount: "17.10", direction: 1, categoryId: "11", walletId: "21" },
    ],
  }
  const selected = [{ rowNo: 1, categoryId: "11", walletId: "21" }]
  const frozen = freezeApplyPlan(preview, { 21: "微信零钱" }, { 11: "维修" }, 50, [], selected)
  assert.equal(frozen.submittedCount, 2)
  assert.equal(frozen.walletRows.length, 1)
  assert.equal(frozen.walletRows[0].walletConfirmed, true)
  assert.equal(frozen.externalRows.length, 0)
  assert.equal(sameApplyPlan(frozen, preview, { 21: "微信零钱" }, { 11: "维修" }, 50, [], selected), true)
  const changed = JSON.parse(JSON.stringify(preview))
  changed.rows[0].walletId = "22"
  assert.equal(sameApplyPlan(frozen, changed, { 21: "微信零钱" }, { 11: "维修" }, 50, [], selected), false)
  assert.throws(() => freezeApplyPlan(preview, {}, {}, 50, [], [{ rowNo: 2, categoryId: "11", walletId: "21" }]))
})

test("apply plan rejects silent truncation beyond 50 selected rows", () => {
  const rows = []
  for (let i = 1; i <= 51; i++) {
    rows.push({
      rowNo: i,
      status: 1,
      billId: null,
      amount: "1.00",
      direction: 1,
      categoryId: "11",
      walletId: "21",
    })
  }
  const frozen = freezeApplyPlan({ batchId: "9", ledgerId: "1", version: 1, contentHash: "x", rows }, {}, {}, 50)
  assert.equal(frozen.submittedCount, 51)
  assert.equal(frozen.rows.length, 50)
  assert.equal(frozen.rowsTruncated, true)
})

test("apply request key is stable per batch/version/content", async () => {
  const a = await buildApplyRequestKeyAsync("9", 3, "abc")
  const b = await buildApplyRequestKeyAsync("9", 3, "abc")
  const c = await buildApplyRequestKeyAsync("9", 4, "abc")
  assert.equal(a, b)
  assert.notEqual(a, c)
  assert.match(a, /^plugin-[0-9a-f]{57}$/)
})

test("same-session apply lock rejects concurrent second until released", () => {
  assert.equal(tryAcquireApplyLock("ses_1"), true)
  assert.equal(tryAcquireApplyLock("ses_1"), false)
  assert.equal(tryAcquireApplyLock("ses_2"), true)
  releaseApplyLock("ses_1")
  assert.equal(tryAcquireApplyLock("ses_1"), true)
  releaseApplyLock("ses_1")
  releaseApplyLock("ses_2")
})
