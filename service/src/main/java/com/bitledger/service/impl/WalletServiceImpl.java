package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.service.WalletService;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 钱包 Service 实现
 */
@Service
public class WalletServiceImpl implements WalletService {

    @Resource
    private WalletMapper walletMapper;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createWallet(WalletBO walletBO) {
        // 校验钱包名称唯一
        validateNameUnique(walletBO.getName());
        // 插入
        Wallet wallet = BeanUtil.toBean(walletBO, Wallet.class);
        walletMapper.insert(wallet);
        return wallet.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateWallet(WalletBO walletBO) {
        // 校验存在
        validateWalletExists(walletBO.getId());
        // 校验钱包名称唯一
        validateNameUnique(walletBO.getName());
        // 更新
        Wallet update = BeanUtil.toBean(walletBO, Wallet.class);
        walletMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteWallet(Long id) {
        // 校验存在
        validateWalletExists(id);
        // 删除
        walletMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Wallet getWallet(Long id) {
        return walletMapper.selectById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<Wallet> getWalletPage(WalletPageBO pageBO) {
        return walletMapper.selectPage(pageBO, new LambdaQueryWrapperX<Wallet>()
                .likeIfPresent(Wallet::getName, pageBO.getName())
                .eqIfPresent(Wallet::getStatus, pageBO.getStatus())
                .orderByDesc(Wallet::getId));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Wallet> getWalletList() {
        return walletMapper.selectList();
    }

    private void validateWalletExists(Long id) {
        if (walletMapper.selectById(id) == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_NOT_EXISTS);
        }
    }

    private void validateNameUnique(String name) {
        if (StrUtil.isBlank(name)) {
            return;
        }
        Wallet wallet = walletMapper.selectOne(Wallet::getName, name);
        if (wallet != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_NAME_EXISTS);
        }
    }

}
