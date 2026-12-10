package com.bitledger.pojo.bo;

import com.bitledger.utils.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 收支账单分页查询 入参对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class BillPageBO extends PageParam {

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 钱包编号
     */
    private Long walletId;

    /**
     * 是否包含关联钱包命中（true 且指定 walletId 时，主钱包 wallet_id 或关联钱包 from_wallet_id 任一端命中，
     * 同一账单只出现一行；默认 false 保持旧单端语义，仅按 wallet_id 匹配）
     */
    private Boolean includeRelatedWallet;

    /**
     * 分类编号
     */
    private Long categoryId;

    /**
     * 标签编号（按标签查账单）
     */
    private Long tagId;

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

    /**
     * 备注关键词（模糊检索）
     */
    private String keyword;

    /**
     * 账单时间 - 起始
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeStart;

    /**
     * 账单时间 - 截止
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeEnd;

}