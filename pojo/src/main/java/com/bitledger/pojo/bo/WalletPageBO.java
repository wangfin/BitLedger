package com.bitledger.pojo.bo;

import com.bitledger.utils.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 钱包分页查询 入参对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WalletPageBO extends PageParam {

    /**
     * 钱包名称，模糊匹配
     */
    private String name;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

}
