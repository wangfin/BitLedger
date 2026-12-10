package com.bitledger.controller;

import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.pojo.bo.LedgerPageBO;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.pojo.vo.LedgerVO;
import com.bitledger.service.LedgerService;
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
 * 账本 Controller
 */
@Tag(name = "账本管理")
@RestController
@RequestMapping("/ledger")
public class LedgerController {

    @Resource
    private LedgerService ledgerService;

    @PostMapping("/create")
    @Operation(summary = "创建账本")
    public Long createLedger(@Valid @RequestBody LedgerBO ledgerBO) {
        return ledgerService.createLedger(ledgerBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新账本")
    public void updateLedger(@Valid @RequestBody LedgerBO ledgerBO) {
        ledgerService.updateLedger(ledgerBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除账本")
    public void deleteLedger(@RequestParam("id") Long id) {
        ledgerService.deleteLedger(id);
    }

    @PutMapping("/reorder")
    @Operation(summary = "重排账本顺序")
    public void reorderLedgers(@Valid @RequestBody LedgerReorderBO reorderBO) {
        ledgerService.reorderLedgers(reorderBO);
    }

    @GetMapping("/get")
    @Operation(summary = "获得账本")
    public LedgerVO getLedger(@RequestParam("id") Long id) {
        Ledger ledger = ledgerService.getLedger(id);
        return BeanUtils.toBean(ledger, LedgerVO.class);
    }

    @GetMapping("/page")
    @Operation(summary = "获得账本分页")
    public PageResult<LedgerVO> getLedgerPage(@Valid LedgerPageBO pageBO) {
        PageResult<Ledger> pageResult = ledgerService.getLedgerPage(pageBO);
        return BeanUtils.toBean(pageResult, LedgerVO.class);
    }

    @GetMapping("/list")
    @Operation(summary = "获得账本列表")
    public List<LedgerVO> getLedgerList() {
        List<Ledger> list = ledgerService.getLedgerList();
        return BeanUtils.toBeanList(list, LedgerVO.class);
    }

}