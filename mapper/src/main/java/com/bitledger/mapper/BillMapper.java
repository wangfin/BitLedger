package com.bitledger.mapper;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillPageScopeTagRow;
import com.bitledger.pojo.vo.BillExportVO;
import com.bitledger.pojo.vo.BillPageScopeCategoryVO;
import com.bitledger.pojo.vo.BillPageScopeItemVO;
import com.bitledger.pojo.vo.BillPageScopeWalletVO;
import com.bitledger.pojo.vo.BillScopeDailyItemVO;
import com.bitledger.pojo.vo.ScopeDailyAggregateVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 收支账单 Mapper
 */
@Mapper
public interface BillMapper extends BaseMapperX<Bill> {

    /**
     * 校验该唯一指纹是否已存在（用于导入去重）
     *
     * @param uniqueKey 导入指纹
     * @return 存在返回 1，不存在返回 0
     */
    Long selectCountByUniqueKey(@Param("uniqueKey") String uniqueKey);

    /**
     * 按导入指纹查询已存在账单 id（用于导入去重命中时建立可验证映射，deleted=0）
     *
     * @param uniqueKey 导入指纹
     * @return 已存在账单 id，不存在返回 null
     */
    Long selectIdByUniqueKey(@Param("uniqueKey") String uniqueKey);

    /**
     * 按目标账本 + 导入指纹查询已存在账单 id（数据备份导入去重专用）。
     * <p>SQL 同时带 ledger_id guard：备份导入的 uniqueKey 已纳入 targetLedgerId，
     * 回查命中只能落在目标账本内，杜绝跨账本同指纹映射到其他账本。
     *
     * @param ledgerId  目标账本编号
     * @param uniqueKey 导入指纹（备份导入私有生成，已含 targetLedgerId）
     * @return 已存在账单 id，不存在返回 null
     */
    Long selectIdByLedgerIdAndUniqueKey(@Param("ledgerId") Long ledgerId, @Param("uniqueKey") String uniqueKey);

    /**
     * 受限来源核对候选：仅同一账本、有限时间窗、限量，包含逻辑删除标记用于区分已删除来源。
     */
    List<Bill> selectSourceReconcileCandidates(@Param("ledgerId") Long ledgerId,
                                               @Param("start") LocalDateTime start,
                                               @Param("end") LocalDateTime end,
                                               @Param("limit") int limit);

    /**
     * 受限补录候选的锁定读取：同一账本/时间窗/限量，包含逻辑删除行；用 next-key 锁与普通账单写入串行，
     * 避免“检查后到账汇总/同额候选插入”的竞态。
     */
    List<Bill> selectSourceReconcileCandidatesForUpdate(@Param("ledgerId") Long ledgerId,
                                                        @Param("start") LocalDateTime start,
                                                        @Param("end") LocalDateTime end,
                                                        @Param("limit") int limit);

    /**
     * 按 id + 账本读取账单，包含逻辑删除行，用于来源核对区分删除/缺失。
     */
    @Select("SELECT * FROM bill WHERE id = #{id} AND ledger_id = #{ledgerId} LIMIT 1")
    Bill selectByIdIncludingDeleted(@Param("id") Long id, @Param("ledgerId") Long ledgerId);

    /**
     * 锁定并读取账单（SELECT ... FOR UPDATE，deleted=0）。
     * <p>用于退款/删除原单等需要同源串行化的路径：在事务内先对该行加写锁，
     * 并发请求同一账单时后到者阻塞，保证"检查重复退款→插入退款→余额更新"或
     * "检查退款链→删除原单"的顺序串行执行。
     *
     * @param id 账单编号
     * @return 账单记录；不存在（或已删除）返回 null
     */
    Bill selectByIdForUpdate(@Param("id") Long id);

    /**
     * 更新账单备注（仅退款二次关联重写使用，deleted=0 守卫）
     *
     * @param id     账单编号
     * @param remark 新备注
     * @return 影响行数
     */
    @Update("UPDATE bill SET remark = #{remark}, update_time = now() WHERE id = #{id} AND deleted = 0")
    int updateRemarkById(@Param("id") Long id, @Param("remark") String remark);

    /**
     * 校验某周期规则在指定期次是否已生成账单（用于周期记账幂等）
     *
     * @param ruleId    周期规则编号
     * @param period    期次标识（如 2026-08 / 2026-W34）
     * @return 存在返回 1，不存在返回 0
     */
    Long selectCountByRecurring(@Param("ruleId") Long ruleId, @Param("period") String period);

    /**
     * 查询当前账本的账单导出列表（含钱包名、分类名，联表）
     *
     * @param ledgerId        账本编号
     * @param billTimeStart   账单时间开始（含，可为空）
     * @param billTimeEnd     账单时间结束（不含，可为空）
     * @return 账单导出行列表（含钱包名、分类名）
     */
    List<BillExportVO> selectExportList(@Param("ledgerId") Long ledgerId,
                                        @Param("billTimeStart") LocalDateTime billTimeStart,
                                        @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * AI 分类落库（带兜底守卫的原子更新，仅当当前仍是兜底分类时才改写，防止覆盖用户手动修改）
     *
     * @param billId      账单 id
     * @param ledgerId    账本 id（隔离条件）
     * @param newCid      新分类 id
     * @param fallbackCid 兜底分类 id（"其他支出/其他收入"）
     * @return 影响行数（0 表示已被手动改过，静默跳过）
     */
    /**
     * 统计当前用户所有账本的记账概览（总条数 + 首笔账单时间）
     * 关联 ledger 表按 user_id 过滤，实现多用户隔离
     *
     * @param userId 用户编号
     * @return 含 totalBillCount（总条数）、firstBillTime（首笔账单时间）的结果映射；无数据时 totalBillCount 为 0、firstBillTime 为 null
     */
    @Select("select count(*) as totalBillCount, min(b.bill_time) as firstBillTime " +
            "from bill b join ledger l on b.ledger_id = l.id and l.user_id = #{userId} " +
            "where b.deleted = 0 and l.deleted = 0")
    Map<String, Object> selectRecordOverview(@Param("userId") Long userId);

    @Update("update bill set category_id = #{newCid}, update_time = now() " +
            "where id = #{billId} and ledger_id = #{ledgerId} and category_id = #{fallbackCid} and deleted = 0")
    int updateCategoryByAi(@Param("billId") Long billId, @Param("ledgerId") Long ledgerId,
                           @Param("newCid") Long newCid, @Param("fallbackCid") Long fallbackCid);

    /**
     * 模板记账候选：取最近 limit 条支出账单的（remark, category_id, wallet_id, amount）原始记录
     * 用于前端做去重，组合作"模板"展示
     *
     * @param ledgerId 账本编号
     * @param limit    最多返回条数
     * @return 最近支出账单原始记录列表（时间倒序）
     */
    List<Bill> selectRecentExpenseTemplates(@Param("ledgerId") Long ledgerId, @Param("limit") int limit);

    /**
     * 更新账单"不计入收支"标记（原子更新，显式 update_time）
     *
     * @param id              账单编号
     * @param ledgerId        账本编号
     * @param excludeFromStat 不计入收支（0否 1是）
     * @return 影响行数
     */
    @Update("UPDATE bill SET exclude_from_stat = #{excludeFromStat}, update_time = now() " +
            "WHERE id = #{id} AND ledger_id = #{ledgerId} AND deleted = 0")
    int updatePurifyFlag(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                         @Param("excludeFromStat") Integer excludeFromStat);

    /**
     * 历史备注专用修复：仅当账单仍属于该账本、未删除且备注与预期旧占位「字节精确」一致时才改写 remark。
     * <p>用 {@code BINARY} 比较避免大小写/重音不敏感排序规则误覆盖，也不把尾随空格差异当成相同；
     * 只更新 remark 列，不触碰钱包、标签、分类、金额、来源键与批次回执。
     *
     * @param id             账单编号
     * @param ledgerId       账本编号（隔离条件）
     * @param expectedRemark 预期旧占位（服务端按来源行 summary 生成）
     * @param newRemark      新备注（空字符串表示明确清空）
     * @return 影响行数（0 表示现值已变/已删除/不匹配）
     */
    @Update("UPDATE bill SET remark = #{newRemark} " +
            "WHERE id = #{id} AND ledger_id = #{ledgerId} AND deleted = 0 " +
            "AND BINARY remark = BINARY #{expectedRemark}")
    int updateRemarkIfExpected(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                               @Param("expectedRemark") String expectedRemark,
                               @Param("newRemark") String newRemark);

    /**
     * 批量改分类：仅更新 category_id（原子更新，带 ledger_id/deleted 守卫，显式 update_time）。
     * <p>不修改余额/金额/时间/钱包等其它字段。
     *
     * @param id         账单编号
     * @param ledgerId   账本编号
     * @param categoryId 新分类编号
     * @return 影响行数
     */
    @Update("UPDATE bill SET category_id = #{categoryId}, update_time = now() " +
            "WHERE id = #{id} AND ledger_id = #{ledgerId} AND deleted = 0")
    int updateCategoryId(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                         @Param("categoryId") Long categoryId);

    // ========== 微信钱包一次性合并迁移：只读预览/影响行数（含软删历史，不改其它字段） ==========

    /** 普通收支（type=1/2）主钱包引用数（含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND wallet_id = #{walletId} AND type IN (1, 2)")
    int countOrdinaryMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 退款（type=7）主钱包引用数（含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND wallet_id = #{walletId} AND type = 7")
    int countRefundMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 转账（type=3）以旧钱包为主钱包、且对方不是合并对端的引用数（含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type = 3 AND wallet_id = #{walletId} "
            + "AND from_wallet_id NOT IN (#{walletId}, #{targetId}) AND from_wallet_id <> 0")
    int countTransferMainLink(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                              @Param("targetId") Long targetId);

    /** 转账（type=3）以旧钱包为关联端、且主钱包不是合并对端的引用数（含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type = 3 AND from_wallet_id = #{walletId} "
            + "AND wallet_id NOT IN (#{walletId}, #{targetId}) AND wallet_id <> 0")
    int countTransferRelatedLink(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                                 @Param("targetId") Long targetId);

    /** 旧钱包与目标钱包之间的真实历史转账（type=3 对端自循环），必须原样保留 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type = 3 AND ("
            + "(wallet_id = #{walletId} AND from_wallet_id = #{targetId}) OR "
            + "(wallet_id = #{targetId} AND from_wallet_id = #{walletId}))")
    int countTransferSelfPair(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                              @Param("targetId") Long targetId);

    /** 债务类型（type=4/5/6）以旧钱包为主钱包、且关联债务端口有效的引用数（含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type IN (4, 5, 6) AND wallet_id = #{walletId} "
            + "AND from_wallet_id NOT IN (#{walletId}, #{targetId}) AND from_wallet_id <> 0")
    int countDebtMainLink(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                          @Param("targetId") Long targetId);

    /** 旧钱包的全部账单引用数（wallet_id 或 from_wallet_id，含软删） */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} "
            + "AND (wallet_id = #{walletId} OR from_wallet_id = #{walletId})")
    int countReferences(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 引用旧钱包但类型不在 1-7 的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} "
            + "AND (wallet_id = #{walletId} OR from_wallet_id = #{walletId}) AND type NOT IN (1, 2, 3, 4, 5, 6, 7)")
    int countUnknownTypeReferences(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 普通收支/退款却带关联钱包端口的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} "
            + "AND (wallet_id = #{walletId} OR from_wallet_id = #{walletId}) "
            + "AND type IN (1, 2, 7) AND from_wallet_id <> 0")
    int countOrdinaryWithRelatedPort(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 两端口都指向旧钱包的借还自循环异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type IN (3, 4, 5, 6) "
            + "AND wallet_id = #{walletId} AND from_wallet_id = #{walletId}")
    int countSelfLoop(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 转账主端口为旧钱包但关联端口缺失的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type = 3 "
            + "AND wallet_id = #{walletId} AND from_wallet_id = 0")
    int countTransferMissingRelated(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 转账关联端口为旧钱包但主端口缺失的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type = 3 "
            + "AND from_wallet_id = #{walletId} AND wallet_id = 0")
    int countTransferMissingMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 债务账单的债务端口指向旧钱包（类型13）的错误端口数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type IN (4, 5, 6) "
            + "AND from_wallet_id = #{walletId}")
    int countDebtWrongPort(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /** 债务账单主端口为旧钱包但债务端口指向目标钱包或缺失的异常数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id = #{ledgerId} AND type IN (4, 5, 6) "
            + "AND wallet_id = #{walletId} AND (from_wallet_id = #{targetId} OR from_wallet_id = 0)")
    int countDebtTargetOrMissingPort(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                                     @Param("targetId") Long targetId);

    /** 其它账本引用本次合并任一端钱包的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill WHERE ledger_id <> #{ledgerId} "
            + "AND (wallet_id IN (#{walletId}, #{targetId}) OR from_wallet_id IN (#{walletId}, #{targetId}))")
    int countForeignLedgerReferences(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                                     @Param("targetId") Long targetId);

    /** 同账本内引用合并任一端、但对应钱包缺失或属于其它账本的异常账单数 */
    @Select("SELECT COUNT(*) FROM bill b "
            + "LEFT JOIN wallet w1 ON b.wallet_id = w1.id "
            + "LEFT JOIN wallet w2 ON b.from_wallet_id = w2.id AND b.from_wallet_id <> 0 "
            + "WHERE b.ledger_id = #{ledgerId} "
            + "AND (b.wallet_id IN (#{walletId}, #{targetId}) OR b.from_wallet_id IN (#{walletId}, #{targetId})) "
            + "AND ((b.wallet_id IN (#{walletId}, #{targetId}) AND (w1.id IS NULL OR w1.ledger_id <> b.ledger_id)) "
            + "OR (b.from_wallet_id IN (#{walletId}, #{targetId}) AND (w2.id IS NULL OR w2.ledger_id <> b.ledger_id)))")
    int countInvalidCounterpartyWallets(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                                        @Param("targetId") Long targetId);

    /** 迁移普通收支与退款主钱包（含软删，保留 deleted） */
    @Update("UPDATE bill SET wallet_id = #{targetId}, update_time = now() "
            + "WHERE ledger_id = #{ledgerId} AND wallet_id = #{walletId} AND type IN (1, 2, 7)")
    int moveOrdinaryAndRefundMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                                  @Param("targetId") Long targetId);

    /** 迁移转账主钱包端（对第三方钱包的关联端保留不动；自循环对端不在此条件内） */
    @Update("UPDATE bill SET wallet_id = #{targetId}, update_time = now() "
            + "WHERE ledger_id = #{ledgerId} AND type = 3 AND wallet_id = #{walletId} "
            + "AND from_wallet_id NOT IN (#{walletId}, #{targetId}) AND from_wallet_id <> 0")
    int moveTransferMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                         @Param("targetId") Long targetId);

    /** 迁移转账关联钱包端（对第三方钱包的关联端） */
    @Update("UPDATE bill SET from_wallet_id = #{targetId}, update_time = now() "
            + "WHERE ledger_id = #{ledgerId} AND type = 3 AND from_wallet_id = #{walletId} "
            + "AND wallet_id NOT IN (#{walletId}, #{targetId}) AND wallet_id <> 0")
    int moveTransferRelated(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                            @Param("targetId") Long targetId);

    /** 迁移债务账单主钱包（债务端口保持独立） */
    @Update("UPDATE bill SET wallet_id = #{targetId}, update_time = now() "
            + "WHERE ledger_id = #{ledgerId} AND type IN (4, 5, 6) AND wallet_id = #{walletId} "
            + "AND from_wallet_id NOT IN (#{walletId}, #{targetId}) AND from_wallet_id <> 0")
    int moveDebtMain(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                     @Param("targetId") Long targetId);

    /**
     * 多账本全天账单明细分页（含来源账本、分类、钱包安全显示数据）。
     * <p>排序固定为 bill_time DESC, id DESC，跨账本全局稳定；调用方保证 ledgerIds 非空。
     *
     * @param ledgerIds 账本编号集合
     * @param start     开始时间（含）
     * @param end       结束时间（不含）
     * @param offset    偏移量（limit 为 null 时为 0；long 防 pageNo*limit 截断）
     * @param limit     每页条数；null 表示不分页
     * @return 当前页账单明细
     */
    List<BillScopeDailyItemVO> selectScopeDailyBillPage(@Param("ledgerIds") List<Long> ledgerIds,
                                                        @Param("start") LocalDateTime start,
                                                        @Param("end") LocalDateTime end,
                                                        @Param("offset") long offset,
                                                        @Param("limit") Integer limit);

    /**
     * 多账本全天账单聚合：总数（含特殊类型/不计收支）与全天收支小计（仅普通收支且计入统计），
     * 并统计参与小计的非人民币/未知币种账单数。
     *
     * @param ledgerIds 账本编号集合（调用方保证非空）
     * @param start     开始时间（含）
     * @param end       结束时间（不含）
     * @return 聚合结果；无数据时 total/小计/计数均为 0
     */
    ScopeDailyAggregateVO selectScopeDailyAggregate(@Param("ledgerIds") List<Long> ledgerIds,
                                                     @Param("start") LocalDateTime start,
                                                     @Param("end") LocalDateTime end);

    /**
     * 多账本账单流的全局稳定游标页。
     */
    List<BillPageScopeItemVO> selectScopeBillPage(@Param("ledgerIds") List<Long> ledgerIds,
                                                   @Param("userId") Long userId,
                                                   @Param("end") LocalDateTime end,
                                                   @Param("cursorTime") LocalDateTime cursorTime,
                                                   @Param("cursorId") Long cursorId,
                                                   @Param("walletId") Long walletId,
                                                   @Param("categoryId") Long categoryId,
                                                   @Param("type") Integer type,
                                                   @Param("limit") int limit);

    /** 范围钱包选项，不取余额。 */
    List<BillPageScopeWalletVO> selectScopeBillWalletOptions(@Param("ledgerIds") List<Long> ledgerIds,
                                                              @Param("userId") Long userId);

    /** 范围分类选项，预置分类按全局身份保留、私有分类按原 ID 保留。 */
    List<BillPageScopeCategoryVO> selectScopeBillCategoryOptions(@Param("ledgerIds") List<Long> ledgerIds,
                                                                  @Param("userId") Long userId);

    /** 钱包筛选归属检查；仅返回是否属于已授权范围。 */
    int countScopeWalletFilter(@Param("ledgerIds") List<Long> ledgerIds,
                               @Param("userId") Long userId, @Param("walletId") Long walletId);

    /** 分类筛选归属检查；仅接受预置分类或当前范围内私有分类。 */
    int countScopeCategoryFilter(@Param("ledgerIds") List<Long> ledgerIds,
                                 @Param("userId") Long userId, @Param("categoryId") Long categoryId);

    /** 当前账单页的同账本标签元数据。 */
    List<BillPageScopeTagRow> selectScopeBillTags(@Param("billIds") List<Long> billIds,
                                                   @Param("ledgerIds") List<Long> ledgerIds,
                                                   @Param("userId") Long userId);

}
