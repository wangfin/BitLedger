package com.bitledger.service;

import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 钱包 Service
 */
public interface WalletService {

    /**
     * 创建钱包
     *
     * @param walletBO 钱包创建入参
     * @return 新建钱包的编号
     */
    Long createWallet(WalletBO walletBO);

    /**
     * 更新钱包
     *
     * @param walletBO 钱包更新入参（id 必填）
     */
    void updateWallet(WalletBO walletBO);

    /**
     * 删除钱包
     *
     * @param id 钱包编号
     */
    void deleteWallet(Long id);

    /**
     * 获得钱包
     *
     * @param id 钱包编号
     * @return 钱包实体，不存在时返回 null
     */
    Wallet getWallet(Long id);

    /**
     * 获得钱包分页
     *
     * @param pageBO 钱包分页查询入参
     * @return 钱包分页结果
     */
    PageResult<Wallet> getWalletPage(WalletPageBO pageBO);

    /**
     * 获得指定账本下的钱包列表
     *
     * @param ledgerId 账本编号
     * @return 该账本下的钱包列表
     */
    List<Wallet> getWalletList(Long ledgerId);

    /**
     * 获得指定账本下的资产汇总
     *
     * @param ledgerId 账本编号
     * @return 资产汇总结果
     */
    WalletAssetSummaryVO getAssetSummary(Long ledgerId);

}
