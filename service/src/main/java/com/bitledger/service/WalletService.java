package com.bitledger.service;

import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 钱包 Service
 */
public interface WalletService {

    /**
     * 创建钱包
     */
    Long createWallet(WalletBO walletBO);

    /**
     * 更新钱包
     */
    void updateWallet(WalletBO walletBO);

    /**
     * 删除钱包
     */
    void deleteWallet(Long id);

    /**
     * 获得钱包
     */
    Wallet getWallet(Long id);

    /**
     * 获得钱包分页
     */
    PageResult<Wallet> getWalletPage(WalletPageBO pageBO);

    /**
     * 获得钱包列表
     */
    List<Wallet> getWalletList();

}
