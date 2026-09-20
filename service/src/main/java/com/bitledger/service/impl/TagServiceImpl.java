package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.TagMapper;
import com.bitledger.pojo.BillTag;
import com.bitledger.pojo.Tag;
import com.bitledger.pojo.bo.TagBO;
import com.bitledger.pojo.vo.TagVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.TagService;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 标签 Service 实现
 */
@Service
public class TagServiceImpl implements TagService {

    @Resource
    private TagMapper tagMapper;

    @Resource
    private BillTagMapper billTagMapper;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createTag(TagBO tagBO) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(tagBO.getLedgerId());
        // 校验同账本标签名称唯一
        validateNameUnique(tagBO.getLedgerId(), tagBO.getName(), null);
        // 优先复用/恢复已逻辑删除的历史同名行（避免删除后无法重建），无则新插入
        Tag deleted = tagMapper.selectDeletedByLedgerName(tagBO.getLedgerId(), tagBO.getName());
        if (deleted != null) {
            tagMapper.restoreById(deleted.getId());
            return deleted.getId();
        }
        // 插入
        Tag tag = new Tag();
        tag.setLedgerId(tagBO.getLedgerId());
        tag.setName(tagBO.getName());
        tagMapper.insert(tag);
        return tag.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateTag(TagBO tagBO) {
        // 校验标签存在
        Tag tag = validateTagExists(tagBO.getId());
        // 校验账本归属（取标签原 ledgerId）
        ledgerService.validateLedgerOwner(tag.getLedgerId());
        // 校验同账本标签名称唯一（排除自身）
        validateNameUnique(tag.getLedgerId(), tagBO.getName(), tagBO.getId());
        // 更新
        Tag update = new Tag();
        update.setId(tagBO.getId());
        update.setName(tagBO.getName());
        tagMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteTag(Long id) {
        // 先查出标签以校验归属（需要 ledgerId）
        Tag tag = tagMapper.selectById(id);
        if (tag == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_NOT_EXISTS);
        }
        // 校验账本归属
        ledgerService.validateLedgerOwner(tag.getLedgerId());
        // 级联逻辑删该标签与账单的关联（账单保留仅摘标签）
        billTagMapper.delete(new LambdaQueryWrapperX<BillTag>()
                .eq(BillTag::getTagId, id));
        // 删除标签
        tagMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Tag getTag(Long id) {
        Tag tag = tagMapper.selectById(id);
        if (tag == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_NOT_EXISTS);
        }
        // 校验账本归属
        ledgerService.validateLedgerOwner(tag.getLedgerId());
        return tag;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Tag> getTagList(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        return tagMapper.selectList(new LambdaQueryWrapperX<Tag>()
                .eq(Tag::getLedgerId, ledgerId)
                .orderByDesc(Tag::getId));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Map<Long, List<TagVO>> listByBillIds(List<Long> billIds) {
        Map<Long, List<TagVO>> result = new HashMap<>();
        if (billIds == null || billIds.isEmpty()) {
            return result;
        }
        // 查询所有未删除的关联记录
        List<BillTag> billTags = billTagMapper.selectList(new LambdaQueryWrapperX<BillTag>()
                .in(BillTag::getBillId, billIds));
        if (billTags.isEmpty()) {
            return result;
        }
        // 收集需要查询的标签 id
        List<Long> tagIds = new ArrayList<>();
        for (BillTag bt : billTags) {
            tagIds.add(bt.getTagId());
        }
        // 查询标签实体（若标签已删则不返回）
        List<Tag> tagList = tagMapper.selectList(new LambdaQueryWrapperX<Tag>()
                .in(Tag::getId, tagIds));
        Map<Long, Tag> tagById = new HashMap<>();
        for (Tag t : tagList) {
            tagById.put(t.getId(), t);
        }
        // 组装 billId -> tags
        Map<Long, List<TagVO>> billToTags = new HashMap<>();
        for (BillTag bt : billTags) {
            Tag tag = tagById.get(bt.getTagId());
            if (tag == null) {
                continue;
            }
            billToTags.computeIfAbsent(bt.getBillId(), k -> new ArrayList<>())
                    .add(BeanUtils.toBean(tag, TagVO.class));
        }
        return billToTags;
    }

    private Tag validateTagExists(Long id) {
        Tag tag = tagMapper.selectById(id);
        if (tag == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_NOT_EXISTS);
        }
        return tag;
    }

    private void validateNameUnique(Long ledgerId, String name, Long excludeId) {
        if (StrUtil.isBlank(name)) {
            return;
        }
        Tag tag = tagMapper.selectOne(new LambdaQueryWrapperX<Tag>()
                .eq(Tag::getLedgerId, ledgerId)
                .eq(Tag::getName, name)
                .ne(excludeId != null, Tag::getId, excludeId));
        if (tag != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_NAME_EXISTS);
        }
    }

}