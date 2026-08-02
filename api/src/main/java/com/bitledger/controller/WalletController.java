package com.bitledger.controller;

import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.vo.WalletVO;
import com.bitledger.service.WalletService;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.CommonResult;
import com.bitledger.utils.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.bitledger.utils.CommonResult.success;

/**
 * 钱包 Controller
 */
@Tag(name = "钱包管理")
@RestController
@RequestMapping("/wallet")
public class WalletController {

    @Resource
    private WalletService walletService;

    @PostMapping("/create")
    @Operation(summary = "创建钱包")
    public CommonResult<Long> createWallet(@Valid @RequestBody WalletBO walletBO) {
        return success(walletService.createWallet(walletBO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新钱包")
    public CommonResult<Boolean> updateWallet(@Valid @RequestBody WalletBO walletBO) {
        walletService.updateWallet(walletBO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除钱包")
    public CommonResult<Boolean> deleteWallet(@RequestParam("id") Long id) {
        walletService.deleteWallet(id);
        return success(true);
    }

    @GetMapping("/get")
    @Operation(summary = "获得钱包")
    public CommonResult<WalletVO> getWallet(@RequestParam("id") Long id) {
        Wallet wallet = walletService.getWallet(id);
        return success(BeanUtils.toBean(wallet, WalletVO.class));
    }

    @GetMapping("/page")
    @Operation(summary = "获得钱包分页")
    public CommonResult<PageResult<WalletVO>> getWalletPage(@Valid WalletPageBO pageBO) {
        PageResult<Wallet> pageResult = walletService.getWalletPage(pageBO);
        return success(BeanUtils.toBean(pageResult, WalletVO.class));
    }

    @GetMapping("/list")
    @Operation(summary = "获得钱包列表")
    public CommonResult<List<WalletVO>> getWalletList() {
        List<Wallet> list = walletService.getWalletList();
        return success(BeanUtils.toBeanList(list, WalletVO.class));
    }

}
