package com.bitledger.pojo.bo;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 多账本账单流查询 入参对象
 */
@Data
public class BillPageScopeBO {

    /** 账本范围（ALL 或 SELECTED） */
    @NotBlank(message = "账本范围不能为空")
    private String scope;

    /** 自选账本编号（仅 SELECTED 使用） */
    private List<String> ledgerIds;

    /** 页游标；由服务端返回的 nextCursor 原样传回 */
    private String cursor;

    /** 每页条数，默认 10，最大 100 */
    private Integer pageSize;

    /** 排他时间上界，格式 yyyy-MM-dd HH:mm:ss；不传表示从最新记录开始 */
    private String billTimeEnd;

    /** 钱包、分类编号及账单类型筛选 */
    private String walletId;
    private String categoryId;
    private Integer type;

    @AssertTrue(message = "每页条数必须为 1~100")
    public boolean isPageSizeValid() {
        return pageSize == null || (pageSize >= 1 && pageSize <= 100);
    }
}
