package com.bitledger.pojo.bo;

import com.bitledger.utils.PageParam;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 多账本全天账单明细查询 入参对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class BillCalendarDayScopeBO extends PageParam {

    /**
     * 账本范围（ALL=当前用户全部启用账本；SELECTED=按 ledgerIds 固定选集）
     */
    @NotBlank(message = "账本范围不能为空")
    private String scope;

    /**
     * 自选账本编号列表（wire 字符串，避免大整数精度丢失；仅 SELECTED 必填且非空，ALL 不得携带非空列表）
     */
    private List<String> ledgerIds;

    /**
     * 日期（格式 yyyy-MM-dd；区间按该日 00:00:00 至次日 00:00:00 左闭右开）
     */
    @NotBlank(message = "日期不能为空")
    private String date;

    /**
     * 仅新日端点：pageSize 只允许显式 -1（不分页）或 1~100；0 不当作不分页。
     * <p>旧 /bill/page 等沿用 PageParam 的既有语义，不受此校验影响。
     */
    @AssertTrue(message = "每页条数必须为 -1（不分页）或 1~100")
    public boolean isPageSizeValid() {
        Integer size = getPageSize();
        return size == null || size == PageParam.PAGE_SIZE_NONE
                || (size >= 1 && size <= 100);
    }
}
