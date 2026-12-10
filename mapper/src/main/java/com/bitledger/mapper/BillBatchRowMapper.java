package com.bitledger.mapper;

import com.bitledger.pojo.BillBatchRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 批量账单草稿行 Mapper
 */
@Mapper
public interface BillBatchRowMapper extends BaseMapperX<BillBatchRow> {

    /**
     * 按提交来源键跨批次读取；含逻辑删除行，防止已提交来源被误判为可重插。
     */
    @Select("SELECT * FROM bill_batch_row "
            + "WHERE user_id = #{userId} AND ledger_id = #{ledgerId} "
            + "AND committed_source_key = #{committedSourceKey} "
            + "AND id <> #{excludeRowId} AND deleted IN (0, 1) "
            + "ORDER BY id DESC LIMIT #{limit}")
    List<BillBatchRow> selectByCommittedSourceKey(@Param("userId") Long userId,
                                                  @Param("ledgerId") Long ledgerId,
                                                  @Param("committedSourceKey") String committedSourceKey,
                                                  @Param("excludeRowId") Long excludeRowId,
                                                  @Param("limit") int limit);

    /**
     * 上传时有限集查询：一次取回多个候选来源键的已提交/已删除批次行（含逻辑删除，按 ID 倒序）。
     * 只用于已登记来源账户别名变体的同源核查，不扫全库。
     */
    @Select({"<script>",
            "SELECT * FROM bill_batch_row WHERE user_id = #{userId} AND ledger_id = #{ledgerId} ",
            "AND committed_source_key IN ",
            "<foreach collection='keys' item='key' open='(' separator=',' close=')'>#{key}</foreach> ",
            "AND deleted IN (0, 1) ORDER BY id DESC LIMIT 5000",
            "</script>"})
    List<BillBatchRow> selectByCommittedSourceKeys(@Param("userId") Long userId,
                                                   @Param("ledgerId") Long ledgerId,
                                                   @Param("keys") List<String> keys);

    /**
     * 锁定指定批次的单行（受限补录逐行复核期间防止来源证据被并发修改）。
     */
    @Select("SELECT * FROM bill_batch_row WHERE batch_id = #{batchId} AND row_no = #{rowNo} "
            + "AND deleted = 0 FOR UPDATE")
    BillBatchRow selectByBatchIdAndRowNoForUpdate(@Param("batchId") Long batchId,
                                                  @Param("rowNo") Integer rowNo);

    /**
     * 锁定指定账单的已入批次来源行（受限补录以批次行/committed_source_key/旧回执核证既有账单不同源，
     * 不依赖可变的账单备注）。最多返回 2 行用于识别多映射歧义。
     */
    @Select("SELECT * FROM bill_batch_row WHERE user_id = #{userId} AND ledger_id = #{ledgerId} "
            + "AND bill_id = #{billId} AND deleted = 0 ORDER BY id DESC LIMIT 2 FOR UPDATE")
    List<BillBatchRow> selectByLinkedBillForUpdate(@Param("userId") Long userId,
                                                   @Param("ledgerId") Long ledgerId,
                                                   @Param("billId") Long billId);

    /**
     * 微信钱包一次性合并迁移：统计仍映射到旧钱包的活草稿行（批次未提交、均未软删）。
     * <p>只用于只读列出，不改写草稿；提交时会按既有入口要求重新选择有效钱包。
     */
    @Select("SELECT COUNT(*) FROM bill_batch_row r JOIN bill_batch b ON b.id = r.batch_id "
            + "WHERE r.ledger_id = #{ledgerId} AND r.wallet_id = #{walletId} "
            + "AND b.status = 0 AND b.deleted = 0 AND r.deleted = 0")
    int countLiveDraftRowsByWallet(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);
}
