package com.bitledger.controller;

import com.bitledger.pojo.bo.TagBO;
import com.bitledger.pojo.vo.TagVO;
import com.bitledger.service.TagService;
import com.bitledger.utils.BeanUtils;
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
 * 标签 Controller
 */
@Tag(name = "标签管理")
@RestController
@RequestMapping("/tag")
public class TagController {

    @Resource
    private TagService tagService;

    @PostMapping("/create")
    @Operation(summary = "创建标签")
    public Long createTag(@Valid @RequestBody TagBO tagBO) {
        return tagService.createTag(tagBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新标签")
    public void updateTag(@Valid @RequestBody TagBO tagBO) {
        tagService.updateTag(tagBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除标签（级联删除账单标签关联，账单保留）")
    public void deleteTag(@RequestParam("id") Long id) {
        tagService.deleteTag(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得标签")
    public TagVO getTag(@RequestParam("id") Long id) {
        com.bitledger.pojo.Tag tag = tagService.getTag(id);
        return BeanUtils.toBean(tag, TagVO.class);
    }

    @GetMapping("/list")
    @Operation(summary = "获得标签列表")
    public List<TagVO> getTagList(@RequestParam("ledgerId") Long ledgerId) {
        List<com.bitledger.pojo.Tag> list = tagService.getTagList(ledgerId);
        return BeanUtils.toBeanList(list, TagVO.class);
    }

}