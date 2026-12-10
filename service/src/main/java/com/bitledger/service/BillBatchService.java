package com.bitledger.service;

import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.BillBatchRowUpdateBO;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 批量账单草稿 Service
 */
public interface BillBatchService {

    /**
     * 上传并解析一个账单文件，生成 owner+ledger 草稿批次。
     *
     * @param fileBytes          文件字节（内存解析，不持久化原文件）
     * @param filename           原始文件名（仅辅助识别，不信任扩展名）
     * @param ledgerId           目标账本
     * @param sourceAccountAlias 用户显式选择的来源账户别名（不是钱包）
     * @param requestKey         上传幂等键（可空）
     * @return 批次摘要
     */
    BillBatchUploadVO upload(byte[] fileBytes, String filename, Long ledgerId,
                             String sourceAccountAlias, String requestKey);

    /**
     * 读取当前 owner 的批次及分页草稿行。
     *
     * @param batchId  批次
     * @param pageNo   页码（1 起）
     * @param pageSize 每页（1~200）
     * @param status   行去向过滤（可空）
     * @return 批次详情
     */
    BillBatchVO getBatch(Long batchId, int pageNo, int pageSize, Integer status);

    /**
     * 外部 AI/站内提交分类、钱包建议；不修改来源金额/时间/身份，不覆盖 owner 手工字段。
     */
    BillBatchVO prepare(BillBatchPrepareBO bo);

    /**
     * owner 手工修订单行分类/钱包；版本不匹配拒绝。
     */
    BillBatchVO updateRow(BillBatchRowUpdateBO bo);

    /**
     * owner 确认当前版本/hash 的 ready 集合，复用账单事务与钱包原子更新。
     */
    BillBatchVO confirm(BillBatchConfirmBO bo);

    /**
     * 读取稳定回执（已提交批次）。
     */
    BillBatchVO getReceipt(Long batchId);

    /**
     * 按 owner + 账本分页查询批次头摘要（MCP 批次发现；不返回来源行）。
     *
     * @param ledgerId  授权账本编号
     * @param pageParam 页码/每页（1~100）
     * @param status    批次状态（0草稿/1已提交，可空）
     * @return 批次头摘要分页
     */
    PageResult<BillBatchSummaryVO> listBatches(Long ledgerId, PageParam pageParam, Integer status);

    /**
     * 只读核对指定批次行与同一授权账本内既有账单的来源关联。
     * <p>仅返回行号、保守结论和唯一有效 billId；不写批次/账单，不返回来源交易号或备注。
     *
     * @param ledgerId 授权账本编号
     * @param batchId  当前 owner 的批次编号
     * @param rowNos   批次行号集合（非空，最多 2000）
     * @return 逐行核对结果
     */
    List<BillSourceReconcileVO> reconcileSources(Long ledgerId, Long batchId, List<Integer> rowNos);

    /**
     * 精确选集入账：只写显式选中且服务端复核合格的行；来源金额/时间/方向/身份不可由调用方指定。
     * <p>存在未显式指定的 ready 行时整次拒绝；部分选中行不合格则返回其去向，其余合格行在一个事务内原子写入。
     * 零合格不写、不改批次；已完成一次 apply 的批次只能用原 requestKey 返回稳定回执。
     *
     * @param bo 批次/版本/摘要/请求键/选集/例外选择
     * @return 最小稳定回执（含逐行去向与分方向金额）
     */
    BillBatchApplyVO applySelected(BillBatchApplyBO bo);

    /**
     * 读取精确选集稳定回执（仅 owner + 批次；请求键可选，不匹配时按不存在处理）。
     */
    BillBatchApplyVO getApplyReceipt(Long batchId, String requestKey);

    /**
     * 是否为一次性许可派生草稿（只读判断；供 MCP 入口决定是否把例外选择交给服务层复核）。
     */
    boolean isPermitDerivedBatch(Long batchId);

    /**
     * 本地整理结构化普通人民币收支直接入账：校验并创建内部批次，复用精确选集同一原子写账路径。
     * <p>同 requestKey 同载荷返回原回执；异载荷拒绝。零合格不写账单/余额；来源重复/历史疑似只返
     * 逐行去向，不自动改名或改类型。该来源独立标记，旧 prepare/update/confirm/apply 不得接管。
     *
     * @param bo 账本/请求键/来源命名空间/结构化记录
     * @return 最小稳定回执（逐行状态与 billId、分方向程序金额/计数）
     */
    BillBatchApplyVO submitStructured(StructuredBillSubmitBO bo);

    /**
     * 按账本 + 原 requestKey 读取本地整理结构化入账回执（仅 owner；不返回来源/备注）。
     */
    BillBatchApplyVO getStructuredReceipt(Long ledgerId, String requestKey);

    /**
     * 受限补录：只执行服务端已批准清单中的固定逐行选集。
     * <p>清单绑定单账本/指定 Token/短期/固定 requestKey；逐行从旧草稿行取金额、方向、时间与来源指纹，
     * 客户端不能覆盖。A1 只在旧结构化拒绝回执、既有账单的已入批次行/committed_source_key/旧回执
     * 能唯一核证不同源时排除该一对；其余行仍走既有来源唯一键与保守同额筛查。
     * <p>外部边界错误整次拒绝；单行业务证据不足/已存在/删除/歧义按行返回稳定状态，其余合格行仍写入。
     * 零合格只持久化逐行回执，不写账单/钱包；数据库/事务异常整笔回滚。
     *
     * @param manifest 已解析并校验的清单
     * @return 最小稳定回执（逐行状态/billId 与程序金额/计数）
     */
    BillBatchApplyVO commitRestricted(RestrictedBillCommitManifest.Manifest manifest);

    /**
     * 按账本 + 清单固定 requestKey + 清单摘要读取受限补录回执（仅 owner；不返回清单摘要/来源/备注）。
     */
    BillBatchApplyVO getRestrictedReceipt(Long ledgerId, String requestKey, String inputHash);
}
