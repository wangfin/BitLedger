package com.bitledger.controller;

import com.bitledger.pojo.bo.WishlistBO;
import com.bitledger.pojo.bo.WishlistSaveBO;
import com.bitledger.pojo.vo.WishlistVO;
import com.bitledger.service.WishlistService;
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
 * 愿望清单管理 Controller
 */
@Tag(name = "愿望清单管理")
@RestController
@RequestMapping("/wishlist")
public class WishlistController {

    @Resource
    private WishlistService wishlistService;

    @PostMapping("/create")
    @Operation(summary = "创建愿望")
    public Long createWishlist(@Valid @RequestBody WishlistBO bo) {
        return wishlistService.createWishlist(bo);
    }

    @PutMapping("/update")
    @Operation(summary = "更新愿望")
    public void updateWishlist(@Valid @RequestBody WishlistBO bo) {
        wishlistService.updateWishlist(bo);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除愿望")
    public void deleteWishlist(@RequestParam("id") Long id) {
        wishlistService.deleteWishlist(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得愿望")
    public WishlistVO getWishlist(@RequestParam("id") Long id) {
        return wishlistService.getWishlist(id);
    }

    @GetMapping("/list")
    @Operation(summary = "获得愿望列表")
    public List<WishlistVO> getWishlistList(@RequestParam("ledgerId") Long ledgerId) {
        return wishlistService.getWishlistList(ledgerId);
    }

    @PostMapping("/save")
    @Operation(summary = "存一笔/取一笔（正存负取）")
    public void saveWishlist(@Valid @RequestBody WishlistSaveBO bo) {
        wishlistService.saveWishlist(bo);
    }

}