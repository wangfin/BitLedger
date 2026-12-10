package com.bitledger.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 作用域能力矩阵回归：旧 scope 不获得新写/回执能力，新 scope 不获得旧全量提交；
 * 两档新编码（read_v2、read_v2_remark、write、write_remark）的草稿只读边界与旧 scope 谓词不变性。
 */
class McpAuthResultScopeTest {

    private McpAuthResult auth(String scope) {
        return new McpAuthResult(1L, 2L, "tester", Set.of(3L), scope);
    }

    @Test
    void oldScopesCannotUseApplyOrReceipt() {
        for (String scope : new String[]{McpAuthResult.SCOPE_READ, McpAuthResult.SCOPE_READ_WITH_REMARK,
                McpAuthResult.SCOPE_BILL_DRAFT, McpAuthResult.SCOPE_BILL_IMPORT}) {
            McpAuthResult auth = auth(scope);
            assertFalse(auth.isBillApplyAllowed(), scope);
            assertFalse(auth.isUnknownTypeExceptionAllowed(), scope);
        }
        assertFalse(auth(McpAuthResult.SCOPE_BILL_DRAFT).isBillIngressAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_BILL_IMPORT).isBillIngressAllowed());
    }

    @Test
    void newScopesGetWorkflowSubsetButNotFullCommitOrRemark() {
        for (String scope : new String[]{McpAuthResult.SCOPE_BILL_APPLY, McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION}) {
            McpAuthResult auth = auth(scope);
            assertTrue(auth.isReadAllowed(), scope);
            assertTrue(auth.isBillDraftAllowed(), scope);
            assertTrue(auth.isBillIngressAllowed(), scope);
            assertTrue(auth.isBillApplyAllowed(), scope);
            assertFalse(auth.isBillCommitAllowed(), scope);
            assertFalse(auth.isBillImportAllowed(), scope);
            assertFalse(auth.isRemarkAllowed(), scope);
        }
        assertFalse(auth(McpAuthResult.SCOPE_BILL_APPLY).isUnknownTypeExceptionAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION).isUnknownTypeExceptionAllowed());
    }

    @Test
    void mergedDailyScopesGetIngressApplyStructuredAndException() {
        for (String scope : new String[]{McpAuthResult.SCOPE_BILL_STRUCTURED,
                McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION}) {
            McpAuthResult auth = auth(scope);
            assertTrue(auth.isReadAllowed(), scope);
            assertTrue(auth.isBillDraftAllowed(), scope);
            assertTrue(auth.isBillIngressAllowed(), scope);
            assertTrue(auth.isBillApplyAllowed(), scope);
            assertTrue(auth.isStructuredSubmitAllowed(), scope);
            assertFalse(auth.isBillCommitAllowed(), scope);
            assertFalse(auth.isBillImportAllowed(), scope);
            assertFalse(auth.isRemarkAllowed(), scope);
            assertFalse(auth.isRemarkRepairAllowed(), scope);
        }
        // 旧 structured 不因新增合并 scope 自动获得例外。
        assertFalse(auth(McpAuthResult.SCOPE_BILL_STRUCTURED).isUnknownTypeExceptionAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION).isUnknownTypeExceptionAllowed());
        assertFalse(auth(McpAuthResult.SCOPE_BILL_STRUCTURED).isMergedStructuredScope());
        assertTrue(auth(McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION).isMergedStructuredScope());
        assertFalse(auth(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION).isMergedStructuredScope());
    }

    @Test
    void readScopesAreUnchanged() {
        assertTrue(auth(McpAuthResult.SCOPE_READ).isReadAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_READ_WITH_REMARK).isReadAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_READ_WITH_REMARK).isRemarkAllowed());
        assertFalse(auth(McpAuthResult.SCOPE_BILL_IMPORT).isRemarkAllowed());
        assertFalse(auth(McpAuthResult.SCOPE_BILL_DRAFT).isReadAllowed());
    }

    @Test
    void remarkRepairScopeGetsOnlyRemarkRepair() {
        McpAuthResult repair = auth(McpAuthResult.SCOPE_BILL_REMARK_REPAIR);
        assertTrue(repair.isRemarkRepairAllowed());
        assertFalse(repair.isReadAllowed());
        assertFalse(repair.isRemarkAllowed());
        assertFalse(repair.isBillDraftAllowed());
        assertFalse(repair.isBillIngressAllowed());
        assertFalse(repair.isBillApplyAllowed());
        assertFalse(repair.isUnknownTypeExceptionAllowed());
        assertFalse(repair.isBillCommitAllowed());
        assertFalse(repair.isBillImportAllowed());
        for (String scope : new String[]{McpAuthResult.SCOPE_READ, McpAuthResult.SCOPE_READ_WITH_REMARK,
                McpAuthResult.SCOPE_BILL_DRAFT, McpAuthResult.SCOPE_BILL_IMPORT,
                McpAuthResult.SCOPE_BILL_APPLY, McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION,
                McpAuthResult.SCOPE_BILL_STRUCTURED, McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION}) {
            assertFalse(auth(scope).isRemarkRepairAllowed(), scope);
        }
    }

    // ==================== 2026-11-26 两档精简 ====================

    private static final String[] LEGACY_SCOPES = {McpAuthResult.SCOPE_READ, McpAuthResult.SCOPE_READ_WITH_REMARK,
            McpAuthResult.SCOPE_BILL_DRAFT, McpAuthResult.SCOPE_BILL_IMPORT, McpAuthResult.SCOPE_BILL_APPLY,
            McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION, McpAuthResult.SCOPE_BILL_STRUCTURED,
            McpAuthResult.SCOPE_BILL_STRUCTURED_EXCEPTION, McpAuthResult.SCOPE_BILL_REMARK_REPAIR};

    @Test
    void twoTierReadScopeGetsDraftReadOnlyButNotPrepareOrApply() {
        for (String scope : new String[]{McpAuthResult.SCOPE_READ_V2, McpAuthResult.SCOPE_READ_V2_REMARK}) {
            McpAuthResult auth = auth(scope);
            // 11 个只读工具 + 批次只读（列表/预览/来源核对）
            assertTrue(auth.isReadAllowed(), scope);
            assertTrue(auth.isTwoTierScope(), scope);
            assertTrue(auth.isTwoTierReadScope(), scope);
            assertFalse(auth.isTwoTierWriteScope(), scope);
            assertTrue(auth.isBillPreviewAllowed(), scope);
            assertTrue(auth.isBillIngressReadAllowed(), scope);
            // 草稿建议/上传/入账/结构化/备注修复/旧整批/例外一律不授予
            assertFalse(auth.isBillPrepareAllowed(), scope);
            assertFalse(auth.isBillIngressWriteAllowed(), scope);
            assertFalse(auth.isBillApplyExecAllowed(), scope);
            assertFalse(auth.isStructuredSubmitExecAllowed(), scope);
            assertFalse(auth.isRemarkRepairExecAllowed(), scope);
            assertFalse(auth.isBillCommitAllowed(), scope);
            assertFalse(auth.isUnknownTypeExceptionAllowed(), scope);
            assertFalse(auth.isBillImportAllowed(), scope);
        }
        assertFalse(auth(McpAuthResult.SCOPE_READ_V2).isRemarkAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_READ_V2_REMARK).isRemarkAllowed());
    }

    @Test
    void twoTierWriteScopeGetsWorkflowButNotCommitOrException() {
        for (String scope : new String[]{McpAuthResult.SCOPE_WRITE, McpAuthResult.SCOPE_WRITE_REMARK}) {
            McpAuthResult auth = auth(scope);
            // read 全部（含可勾备注由 includeRemark 变体决定）
            assertTrue(auth.isReadAllowed(), scope);
            assertTrue(auth.isBillPreviewAllowed(), scope);
            assertTrue(auth.isBillIngressReadAllowed(), scope);
            // write 独有：建议、上传、精确选集、结构化、备注修复
            assertTrue(auth.isBillPrepareAllowed(), scope);
            assertTrue(auth.isBillIngressWriteAllowed(), scope);
            assertTrue(auth.isBillApplyExecAllowed(), scope);
            assertTrue(auth.isStructuredSubmitExecAllowed(), scope);
            assertTrue(auth.isRemarkRepairExecAllowed(), scope);
            // 不授予旧整批与 UNKNOWN_TYPE 例外
            assertFalse(auth.isBillCommitAllowed(), scope);
            assertFalse(auth.isBillImportAllowed(), scope);
            assertFalse(auth.isUnknownTypeExceptionAllowed(), scope);
        }
        assertFalse(auth(McpAuthResult.SCOPE_WRITE).isRemarkAllowed());
        assertTrue(auth(McpAuthResult.SCOPE_WRITE_REMARK).isRemarkAllowed());
    }

    @Test
    void legacyScopesKeepExecutionPredicatesUnchanged() {
        for (String scope : LEGACY_SCOPES) {
            McpAuthResult auth = auth(scope);
            assertFalse(auth.isTwoTierScope(), scope);
            // 新增谓词对旧 scope 必须严格等于原谓词，不因两档发布连带扩权/缩权
            assertEquals(auth.isBillDraftAllowed(), auth.isBillPreviewAllowed(), "preview " + scope);
            assertEquals(auth.isBillDraftAllowed(), auth.isBillPrepareAllowed(), "prepare " + scope);
            assertEquals(auth.isBillIngressAllowed(), auth.isBillIngressReadAllowed(), "ingressRead " + scope);
            assertEquals(auth.isBillIngressAllowed(), auth.isBillIngressWriteAllowed(), "ingressWrite " + scope);
            assertEquals(auth.isBillApplyAllowed(), auth.isBillApplyExecAllowed(), "apply " + scope);
            assertEquals(auth.isStructuredSubmitAllowed(), auth.isStructuredSubmitExecAllowed(), "structured " + scope);
            assertEquals(auth.isRemarkRepairAllowed(), auth.isRemarkRepairExecAllowed(), "remarkRepair " + scope);
            // 备注出站仍只由旧 read_with_remark 决定
            assertEquals(McpAuthResult.SCOPE_READ_WITH_REMARK.equals(scope), auth.isRemarkAllowed(), "remark " + scope);
        }
    }
}
