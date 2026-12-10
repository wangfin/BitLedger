package com.bitledger.controller;

import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.CategoryBO;
import com.bitledger.pojo.bo.CategoryPageBO;
import com.bitledger.pojo.vo.CategoryVO;
import com.bitledger.service.CategoryService;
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
 * 收支分类 Controller
 */
@Tag(name = "收支分类管理")
@RestController
@RequestMapping("/category")
public class CategoryController {

    @Resource
    private CategoryService categoryService;

    @PostMapping("/create")
    @Operation(summary = "创建分类")
    public Long createCategory(@Valid @RequestBody CategoryBO categoryBO) {
        return categoryService.createCategory(categoryBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新分类")
    public void updateCategory(@Valid @RequestBody CategoryBO categoryBO) {
        categoryService.updateCategory(categoryBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除分类")
    public void deleteCategory(@RequestParam("id") Long id) {
        categoryService.deleteCategory(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得分类")
    public CategoryVO getCategory(@RequestParam("id") Long id) {
        Category category = categoryService.getCategory(id);
        return BeanUtils.toBean(category, CategoryVO.class);
    }

    @GetMapping("/page")
    @Operation(summary = "获得分类分页")
    public PageResult<CategoryVO> getCategoryPage(@Valid CategoryPageBO pageBO) {
        PageResult<Category> pageResult = categoryService.getCategoryPage(pageBO);
        return BeanUtils.toBean(pageResult, CategoryVO.class);
    }

    @GetMapping("/list")
    @Operation(summary = "获得分类列表（预置 + 当前账本私有）")
    public List<CategoryVO> getCategoryList(@RequestParam("ledgerId") Long ledgerId) {
        List<Category> list = categoryService.getCategoryList(ledgerId);
        return BeanUtils.toBeanList(list, CategoryVO.class);
    }

}