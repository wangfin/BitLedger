package com.bitledger.controller;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.bo.BillBatchDeleteBO;
import com.bitledger.pojo.bo.BillBatchUpdateCategoryBO;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.BillPageScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillPageScopeVO;
import com.bitledger.pojo.vo.BillDailyGroupVO;
import com.bitledger.pojo.vo.BillTemplateVO;
import com.bitledger.pojo.vo.BillVO;
import com.bitledger.pojo.vo.TagVO;
import com.bitledger.service.BillService;
import com.bitledger.service.TagService;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 收支账单 Controller
 */
@Tag(name = "收支账单管理")
@RestController
@RequestMapping("/bill")
public class BillController {

    @Resource
    private BillService billService;

    @Resource
    private TagService tagService;

    @PostMapping("/create")
    @Operation(summary = "创建账单")
    public Long createBill(@Valid @RequestBody BillBO billBO) {
        return billService.createBill(billBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新账单")
    public void updateBill(@Valid @RequestBody BillBO billBO) {
        billService.updateBill(billBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除账单")
    public void deleteBill(@RequestParam("id") Long id) {
        billService.deleteBill(id);
    }

    /**
     * 批量删除账单（单事务整批成功/整批回滚）
     */
    @PostMapping("/batch-delete")
    @Operation(summary = "批量删除账单")
    public Integer batchDeleteBill(@Valid @RequestBody BillBatchDeleteBO batchBO) {
        return billService.deleteBillBatch(batchBO);
    }

    /**
     * 批量修改账单分类（单事务整批成功/整批回滚，仅收支账单）
     */
    @PutMapping("/batch-category")
    @Operation(summary = "批量修改账单分类")
    public Integer batchUpdateCategory(@Valid @RequestBody BillBatchUpdateCategoryBO batchBO) {
        return billService.updateBillCategoryBatch(batchBO);
    }

    @GetMapping("/get")
    @Operation(summary = "获得账单")
    public BillVO getBill(@RequestParam("id") Long id) {
        Bill bill = billService.getBill(id);
        BillVO vo = BeanUtils.toBean(bill, BillVO.class);
        fillBillExtras(bill, vo);
        Map<Long, List<TagVO>> tagsByBill = tagService.listByBillIds(Collections.singletonList(id));
        vo.setTags(tagsByBill.getOrDefault(id, new ArrayList<>()));
        return vo;
    }

    /**
     * 退款：复制原账单，type=7，钱包加回
     */
    @PostMapping("/refund")
    @Operation(summary = "退款：复制原账单，type=7，钱包加回")
    public Long refundBill(@RequestParam("id") Long id) {
        return billService.refundBill(id);
    }

    @GetMapping("/page")
    @Operation(summary = "获得账单分页")
    public PageResult<BillVO> getBillPage(@Valid BillPageBO pageBO) {
        PageResult<Bill> pageResult = billService.getBillPage(pageBO);
        List<Bill> rawBills = pageResult.getList();
        PageResult<BillVO> voPage = BeanUtils.toBean(pageResult, BillVO.class);
        assembleTags(voPage.getList());
        fillExtrasBatch(rawBills, voPage.getList());
        return voPage;
    }

    @PostMapping("/page/scope")
    @Operation(summary = "获得多账本只读账单流")
    public BillPageScopeVO getBillPageScope(@Valid @RequestBody BillPageScopeBO scopeBO) {
        return billService.getBillPageScope(scopeBO);
    }

    /**
     * 批量填充账单扩展字段（sourceTypeName/isRefund/relatedBillId）：从原始 Bill 按 id 映射回填到 VO
     */
    private void fillExtrasBatch(List<Bill> rawList, List<BillVO> voList) {
        if (rawList == null || rawList.isEmpty() || voList == null || voList.isEmpty()) {
            return;
        }
        Map<Long, Bill> m = rawList.stream()
                .collect(Collectors.toMap(Bill::getId, b -> b, (a, b) -> a));
        for (BillVO vo : voList) {
            Bill b = m.get(vo.getId());
            if (b != null) fillBillExtras(b, vo);
        }
    }

    /**
     * 批量组装账单标签，避免 N+1 查询
     */
    private void assembleTags(List<BillVO> bills) {
        if (bills == null || bills.isEmpty()) {
            return;
        }
        List<Long> billIds = bills.stream().map(BillVO::getId).collect(Collectors.toList());
        Map<Long, List<TagVO>> tagsByBill = tagService.listByBillIds(billIds);
        for (BillVO bill : bills) {
            List<TagVO> tags = tagsByBill.getOrDefault(bill.getId(), new ArrayList<>());
            bill.setTags(tags);
        }
    }

    /**
     * 填充账单详情扩展字段：不计入预算、记录方式（中文名）、退款标志与关联账单编号
     */
    private void fillBillExtras(Bill bill, BillVO vo) {
        vo.setExcludeFromBudget(bill.getExcludeFromBudget());
        vo.setSourceType(bill.getSourceType());
        vo.setSourceTypeName(mapSourceTypeName(bill.getSourceType()));
        String remark = bill.getRemark() == null ? "" : bill.getRemark();
        vo.setIsRefund(remark.startsWith("退款-原账单"));
        if (vo.getIsRefund()) {
            int l = remark.indexOf('[');
            int r = remark.indexOf(']', l + 1);
            if (l >= 0 && r > l) {
                try { vo.setRelatedBillId(Long.parseLong(remark.substring(l + 1, r))); }
                catch (NumberFormatException ignored) {}
            }
        }
    }

    /**
     * 记录方式中文名映射（1页面添加 2导入 3AI识图 4周期记账 5模板记账）
     */
    private String mapSourceTypeName(Integer st) {
        if (st == null) return "页面添加";
        switch (st) {
            case 1: return "页面添加";
            case 2: return "导入";
            case 3: return "AI识图";
            case 4: return "周期记账";
            case 5: return "模板记账";
            default: return "未知";
        }
    }

    @GetMapping("/daily-group")
    @Operation(summary = "获得按日分组账单流")
    public List<BillDailyGroupVO> getDailyGroup(@RequestParam("ledgerId") Long ledgerId,
                                                @RequestParam("month") String month) {
        return billService.getDailyGroup(ledgerId, month);
    }

    /**
     * 多账本某日全天账单明细（POST 纯只读：范围 + 字符串 ID 列表可精确绑定）
     */
    @PostMapping("/calendar-day/scope")
    @Operation(summary = "获得多账本全天账单明细（全局稳定分页）")
    public BillCalendarDayScopeVO getCalendarDayScope(@Valid @RequestBody BillCalendarDayScopeBO scopeBO) {
        return billService.getCalendarDayScope(scopeBO);
    }

    @GetMapping("/templates")
    @Operation(summary = "模板记账候选：最近 50 条支出账单去重")
    public List<BillTemplateVO> listTemplates(@RequestParam("ledgerId") Long ledgerId) {
        return billService.listTemplates(ledgerId);
    }

}
