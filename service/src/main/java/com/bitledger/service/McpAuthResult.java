package com.bitledger.service;

import java.util.Set;

/**
 * MCP 授权 Token 校验结果（由专用授权层从 Token 解析出的已验证身份与授权边界）
 * <p>工具执行一律以此对象为准建立执行身份，绝不信任模型参数携带的 userId / Session 身份。
 */
public class McpAuthResult {

    /**
     * 授权作用域：只读（账单备注不出站）
     */
    public static final String SCOPE_READ = "read";

    /**
     * 授权作用域：只读含账单备注
     */
    public static final String SCOPE_READ_WITH_REMARK = "read_with_remark";

    /**
     * 授权作用域：批量账单草稿建议（不包含完整备注；不提供金融提交）
     */
    public static final String SCOPE_BILL_DRAFT = "bill_draft";

    /**
     * 授权作用域：自主导入（普通只读 + 批量草稿 + 金融提交；仍不包含完整备注）
     * <p>2026-11-17 用户批准的高权限委托作用域；仅本人 JWT 创建、显式风险同意且自主导入开关启用时可用。
     */
    public static final String SCOPE_BILL_IMPORT = "bill_import";

    /**
     * 授权作用域：精确选集快速入账（普通只读 + 草稿/上传子集 + {@code apply_bill_import}/{@code get_bill_import_receipt}）
     * <p>不含旧 {@code bill_import} 的全量 ready 提交；不允许 UNKNOWN_TYPE 例外行。
     */
    public static final String SCOPE_BILL_APPLY = "bill_apply";

    /**
     * 授权作用域：精确选集快速入账 + 有服务端证据的 UNKNOWN_TYPE 普通收支例外
     * <p>仍不含旧全量提交；例外开关与逐行证据由服务端独立复核。
     */
    public static final String SCOPE_BILL_APPLY_EXCEPTION = "bill_apply_exception";

    /**
     * 授权范围：历史备注专用修复（仅备注列条件更新；默认关闭、短期、单账本、清单摘要绑定）。
     */
    public static final String SCOPE_BILL_REMARK_REPAIR = "bill_remark_repair";

    /**
     * 授权范围：本地整理普通人民币收支（含普通只读、草稿能力与精确选集；另可调用
     * {@code submit_structured_bills} 直接提交结构化普通收支；不含例外、旧整批或完整备注）。
     */
    public static final String SCOPE_BILL_STRUCTURED = "bill_structured";

    /**
     * 授权范围：日常账单合并授权（普通只读 + 上传/草稿 + 精确选集 + 本地整理结构化，并含原有
     * 服务端证据一致的 UNKNOWN_TYPE 例外；不含旧整批、完整备注或备注修复）。
     * <p>这是新签发界面的“含受限补录”模式；旧 {@code bill_structured} 不因本 scope 发布而自动获得例外。
     */
    public static final String SCOPE_BILL_STRUCTURED_EXCEPTION = "bill_structured_exception";

    /**
     * 授权作用域（2026-11-26 两档精简新增）：只读档，含 11 个业务只读工具 +
     * 批次列表/预览/来源核对（仍不返回完整备注）
     * <p>持久化内部编码；API/VO 层映射回 {@code read} + includeRemark。旧值 {@code read} 保留给既有 Token，
     * 两者必须可区分（新 read 多 3 个草稿只读工具权限）。
     */
    public static final String SCOPE_READ_V2 = "read_v2";

    /**
     * 授权作用域（两档精简新增）：只读档 + 备注出站
     */
    public static final String SCOPE_READ_V2_REMARK = "read_v2_remark";

    /**
     * 授权作用域（两档精简新增）：读写档（只读能力 + 草稿建议/上传 + 精确选集 + 结构化提交 + 备注修复；
     * 不含旧整批提交与 UNKNOWN_TYPE 例外）
     * <p>仍由两档签发门禁（MCP_WRITE_ENABLED + riskConsent）控制，旧 7 开关按各自路径继续生效。
     */
    public static final String SCOPE_WRITE = "write";

    /**
     * 授权作用域（两档精简新增）：读写档 + 备注出站
     */
    public static final String SCOPE_WRITE_REMARK = "write_remark";

    /**
     * 授权记录编号（system_mcp_token.id，用于每次工具执行入口/出站前按 id 复核 Token 是否仍有效/未撤销）
     */
    private final Long tokenId;

    /**
     * 用户编号（已验证存在且启用）
     */
    private final Long userId;

    /**
     * 用户名
     */
    private final String username;

    /**
     * 授权账本编号集合（仅这些账本可被工具访问，不自动授权未来账本）
     */
    private final Set<Long> ledgerIds;

    /**
     * 授权作用域（两档新编码 read_v2 / read_v2_remark / write / write_remark；旧 Token 执行兼容
     * read / read_with_remark / bill_draft / bill_import / bill_apply / bill_apply_exception /
     * bill_structured / bill_structured_exception / bill_remark_repair）
     */
    private final String scope;

    public McpAuthResult(Long tokenId, Long userId, String username, Set<Long> ledgerIds, String scope) {
        this.tokenId = tokenId;
        this.userId = userId;
        this.username = username;
        this.ledgerIds = ledgerIds;
        this.scope = scope;
    }

    public Long getTokenId() {
        return tokenId;
    }

    public Long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public Set<Long> getLedgerIds() {
        return ledgerIds;
    }

    public String getScope() {
        return scope;
    }

    /**
     * 判断某账本是否在授权范围内
     *
     * @param ledgerId 账本编号
     * @return true 表示已授权
     */
    public boolean isLedgerAuthorized(Long ledgerId) {
        return ledgerId != null && ledgerIds != null && ledgerIds.contains(ledgerId);
    }

    /**
     * 判断是否允许输出账单备注（read_with_remark，或两档编码中含备注出站的 read_v2_remark / write_remark 才允许）
     *
     * @return true 表示允许
     */
    public boolean isRemarkAllowed() {
        return SCOPE_READ_WITH_REMARK.equals(scope) || SCOPE_READ_V2_REMARK.equals(scope)
                || SCOPE_WRITE_REMARK.equals(scope);
    }

    /**
     * 判断是否允许批量账单草稿工具（bill_draft、自主导入 bill_import 或新的精确选集作用域；旧只读不自动升级）。
     */
    public boolean isBillDraftAllowed() {
        return SCOPE_BILL_DRAFT.equals(scope) || SCOPE_BILL_IMPORT.equals(scope) || isBillApplyAllowed();
    }

    /**
     * 判断是否允许金融提交工具（仅自主导入 bill_import；bill_draft/精确选集/旧只读一律拒绝）。
     */
    public boolean isBillCommitAllowed() {
        return SCOPE_BILL_IMPORT.equals(scope);
    }

    /**
     * 判断是否为自主导入作用域（旧 {@code bill_import} 全量提交语义；新作用域不隐式获得）。
     */
    public boolean isBillImportAllowed() {
        return SCOPE_BILL_IMPORT.equals(scope);
    }

    /**
     * 判断是否为精确选集快速入账作用域（bill_apply、bill_apply_exception、合并型 bill_structured 或
     * bill_structured_exception；旧 scope 不升级）。bill_structured 只获得普通精确选集，不获得例外。
     */
    public boolean isBillApplyAllowed() {
        return SCOPE_BILL_APPLY.equals(scope) || SCOPE_BILL_APPLY_EXCEPTION.equals(scope)
                || SCOPE_BILL_STRUCTURED.equals(scope) || SCOPE_BILL_STRUCTURED_EXCEPTION.equals(scope);
    }

    /**
     * 判断是否允许本地整理结构化直接入账工具（bill_structured 或合并型 bill_structured_exception；
     * 其它 scope 一律拒绝）。
     */
    public boolean isStructuredSubmitAllowed() {
        return SCOPE_BILL_STRUCTURED.equals(scope) || SCOPE_BILL_STRUCTURED_EXCEPTION.equals(scope);
    }

    /**
     * 判断是否允许 UNKNOWN_TYPE 例外（bill_apply_exception 或合并型 bill_structured_exception；
     * bill_apply / bill_structured 与旧 scope 一律拒绝）。
     */
    public boolean isUnknownTypeExceptionAllowed() {
        return SCOPE_BILL_APPLY_EXCEPTION.equals(scope) || SCOPE_BILL_STRUCTURED_EXCEPTION.equals(scope);
    }

    /**
     * 是否为合并型日常账单 scope（含受限补录）。
     * <p>该 scope 的例外能力依赖 structured 开关；旧 {@code bill_apply_exception} 不受此联动影响。
     */
    public boolean isMergedStructuredScope() {
        return SCOPE_BILL_STRUCTURED_EXCEPTION.equals(scope);
    }

    /**
     * 仅备注修复 scope：不获得业务读、普通/例外入账或历史备注读取能力。
     */
    public boolean isRemarkRepairAllowed() {
        return SCOPE_BILL_REMARK_REPAIR.equals(scope);
    }

    /**
     * 判断是否允许本地受限接入的批次发现/来源核对/上传子集（bill_import 或精确选集作用域）。
     */
    public boolean isBillIngressAllowed() {
        return SCOPE_BILL_IMPORT.equals(scope) || isBillApplyAllowed();
    }

    /**
     * 判断是否允许旧 11 个只读工具（read / read_with_remark / 两档 read_v2*、write* / 自主导入 / 精确选集作用域）。
     * <p>完整备注仍只由 {@link #isRemarkAllowed()} 决定，其它作用域不隐含备注出站。
     */
    public boolean isReadAllowed() {
        return SCOPE_READ.equals(scope) || SCOPE_READ_WITH_REMARK.equals(scope)
                || SCOPE_BILL_IMPORT.equals(scope) || isBillApplyAllowed() || isTwoTierScope();
    }

    /**
     * 是否为 2026-11-26 两档精简签发的新编码（read_v2 / read_v2_remark / write / write_remark）。
     * <p>只用于新增准入谓词，旧 9 种 scope 的既有谓词语义保持逐条不变。
     */
    public boolean isTwoTierScope() {
        return isTwoTierReadScope() || isTwoTierWriteScope();
    }

    /**
     * 是否为新「只读」档（read_v2 / read_v2_remark；读写档也包含只读能力）
     */
    public boolean isTwoTierReadScope() {
        return SCOPE_READ_V2.equals(scope) || SCOPE_READ_V2_REMARK.equals(scope) || isTwoTierWriteScope();
    }

    /**
     * 是否为新「读写」档（write / write_remark）
     */
    public boolean isTwoTierWriteScope() {
        return SCOPE_WRITE.equals(scope) || SCOPE_WRITE_REMARK.equals(scope);
    }

    /**
     * 预览草稿（只读）：旧草稿类作用域，或新两档（新只读档可预览，但不含建议写入）
     */
    public boolean isBillPreviewAllowed() {
        return isBillDraftAllowed() || isTwoTierReadScope();
    }

    /**
     * 保存分类/钱包建议（写）：旧草稿类作用域，或新读写档；新只读档明确不允许
     */
    public boolean isBillPrepareAllowed() {
        return isBillDraftAllowed() || isTwoTierWriteScope();
    }

    /**
     * 批次发现/来源核对（只读）：旧 ingress 作用域，或新两档
     */
    public boolean isBillIngressReadAllowed() {
        return isBillIngressAllowed() || isTwoTierReadScope();
    }

    /**
     * 二进制上传建草稿（写）：旧 ingress 作用域，或新读写档
     */
    public boolean isBillIngressWriteAllowed() {
        return isBillIngressAllowed() || isTwoTierWriteScope();
    }

    /**
     * 精确选集入账及回执：旧精确选集作用域，或新读写档（旧 scope 语义不变）
     */
    public boolean isBillApplyExecAllowed() {
        return isBillApplyAllowed() || isTwoTierWriteScope();
    }

    /**
     * 本地整理结构化提交及回执：旧结构化作用域，或新读写档（旧 scope 语义不变）
     */
    public boolean isStructuredSubmitExecAllowed() {
        return isStructuredSubmitAllowed() || isTwoTierWriteScope();
    }

    /**
     * 历史备注修复入口：旧备注修复作用域，或新读写档（清单摘要/单账本/行数限制由入口继续校验）
     */
    public boolean isRemarkRepairExecAllowed() {
        return isRemarkRepairAllowed() || isTwoTierWriteScope();
    }

}
