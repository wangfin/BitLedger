package com.bitledger.service;

import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.bitledger.pojo.vo.BillRemarkRepairReceiptVO;

import java.util.List;

/**
 * 历史备注专用修复：只对已批准清单内的行做「备注列」条件更新。
 * <p>不读取/返回备注内容，不触碰钱包、标签、分类、金额、来源键与批次回执。
 */
public interface BillRemarkRepairService {

    /**
     * 执行一次清单内的备注条件更新。
     *
     * @param ledgerId    单一授权账本（调用方已完成 Token 账本归属校验）
     * @param purpose     本次用途标识（仅审计标签，参与清单摘要）
     * @param claimSha256 请求声明的清单摘要（可空；非空时必须与服务端重算一致）
     * @param items       清单行（原样字符串标识，服务端严格校验）
     * @return 短回执（计数 + 行号/状态，不含备注内容）
     */
    BillRemarkRepairReceiptVO apply(Long ledgerId, String purpose, String claimSha256,
                                    List<BillRemarkRepairItemBO> items);
}
