package com.bitledger.controller;

import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.pojo.vo.WalletVO;
import com.bitledger.service.WalletService;
import com.bitledger.utils.BeanUtils;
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
    public Long createWallet(@Valid @RequestBody WalletBO walletBO) {
        return walletService.createWallet(walletBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新钱包")
    public void updateWallet(@Valid @RequestBody WalletBO walletBO) {
        walletService.updateWallet(walletBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除钱包")
    public void deleteWallet(@RequestParam("id") Long id) {
        walletService.deleteWallet(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得钱包")
    public WalletVO getWallet(@RequestParam("id") Long id) {
        Wallet wallet = walletService.getWallet(id);
        return BeanUtils.toBean(wallet, WalletVO.class);
    }

    @GetMapping("/page")
    @Operation(summary = "获得钱包分页")
    public PageResult<WalletVO> getWalletPage(@Valid WalletPageBO pageBO) {
        PageResult<Wallet> pageResult = walletService.getWalletPage(pageBO);
        return BeanUtils.toBean(pageResult, WalletVO.class);
    }

    @GetMapping("/list")
    @Operation(summary = "获得钱包列表")
    public List<WalletVO> getWalletList(@RequestParam("ledgerId") Long ledgerId) {
        List<Wallet> list = walletService.getWalletList(ledgerId);
        return BeanUtils.toBeanList(list, WalletVO.class);
    }

    @GetMapping("/asset-summary")
    @Operation(summary = "获得钱包资产汇总")
    public WalletAssetSummaryVO getAssetSummary(@RequestParam("ledgerId") Long ledgerId) {
        return walletService.getAssetSummary(ledgerId);
    }

    /**
     * 多账本资产分组当前快照（POST 纯只读；按账本分组，不返回跨账本净资产总数）
     */
    @PostMapping("/asset-summary/scope")
    @Operation(summary = "获得多账本资产分组当前快照（不返回跨账本净资产总数）")
    public WalletAssetScopeVO getAssetScope(@Valid @RequestBody WalletScopeBO scopeBO) {
        return walletService.getAssetScope(scopeBO);
    }

}
