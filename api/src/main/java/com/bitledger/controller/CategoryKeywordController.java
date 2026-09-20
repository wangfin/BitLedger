package com.bitledger.controller;

import com.bitledger.pojo.bo.CategoryKeywordBO;
import com.bitledger.pojo.vo.CategoryKeywordVO;
import com.bitledger.service.CategoryKeywordService;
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
 * 分类关键词映射 Controller
 */
@Tag(name = "分类关键词管理")
@RestController
@RequestMapping("/category-keyword")
public class CategoryKeywordController {

    @Resource
    private CategoryKeywordService categoryKeywordService;

    @PostMapping("/create")
    @Operation(summary = "创建分类关键词规则")
    public Long createCategoryKeyword(@Valid @RequestBody CategoryKeywordBO categoryKeywordBO) {
        return categoryKeywordService.createCategoryKeyword(categoryKeywordBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新分类关键词规则")
    public void updateCategoryKeyword(@Valid @RequestBody CategoryKeywordBO categoryKeywordBO) {
        categoryKeywordService.updateCategoryKeyword(categoryKeywordBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除分类关键词规则")
    public void deleteCategoryKeyword(@RequestParam("id") Long id) {
        categoryKeywordService.deleteCategoryKeyword(id);
    }

    @GetMapping("/list")
    @Operation(summary = "获得分类关键词规则列表")
    public List<CategoryKeywordVO> getCategoryKeywordList(@RequestParam("ledgerId") Long ledgerId) {
        return categoryKeywordService.getCategoryKeywordList(ledgerId);
    }

}