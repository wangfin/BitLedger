package com.bitledger.service.impl;

import com.bitledger.mapper.CategoryKeywordMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.CategoryKeyword;
import com.bitledger.pojo.vo.CategoryKeywordVO;
import com.bitledger.service.LedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分类关键词 Service N+1 优化回归测试
 * <p>验证：规则列表/关键词命中批量取分类（一次 selectByIds），不再逐条 selectById（N+1）；
 * 缺失对象展示语义保持（分类已删则字段置空）。
 */
class CategoryKeywordServiceImplTest {

    private CategoryKeywordServiceImpl service;
    private CategoryKeywordMapper keywordMapper;
    private CategoryMapper categoryMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        service = new CategoryKeywordServiceImpl();
        keywordMapper = mock(CategoryKeywordMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        ledgerService = mock(LedgerService.class);
        inject(service, "categoryKeywordMapper", keywordMapper);
        inject(service, "categoryMapper", categoryMapper);
        inject(service, "ledgerService", ledgerService);
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<CategoryKeyword> rules(int n) {
        List<CategoryKeyword> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            CategoryKeyword k = new CategoryKeyword();
            k.setId((long) i);
            k.setLedgerId(10L);
            k.setKeyword("kw" + i);
            k.setCategoryId((long) i);
            k.setSort(i);
            list.add(k);
        }
        return list;
    }

    @Test
    void getCategoryKeywordList_batchesCategories_notNplus1() {
        when(keywordMapper.selectList(Mockito.any())).thenReturn(rules(30));
        when(categoryMapper.selectByIds(Mockito.anyCollection())).thenAnswer(inv -> {
            List<Category> cats = new ArrayList<>();
            for (Object idObj : (java.util.Collection<?>) inv.getArgument(0)) {
                Long id = (Long) idObj;
                Category c = new Category();
                c.setId(id);
                c.setName("分类" + id);
                c.setType(1);
                cats.add(c);
            }
            return cats;
        });

        List<CategoryKeywordVO> result = service.getCategoryKeywordList(10L);

        assertEquals(30, result.size());
        // SQL 次数级别：规则 1 次 + 分类批量 1 次 = 共 2 次查询
        verify(keywordMapper).selectList(Mockito.any());
        verify(categoryMapper).selectByIds(Mockito.anyCollection());
        verify(categoryMapper, never()).selectById(anyLong());
        assertEquals("分类1", result.get(0).getCategoryName());
        assertNotNull(result.get(0).getCategoryType());
    }

    @Test
    void matchByKeyword_batchesCategories_notNplus1() {
        when(keywordMapper.selectList(Mockito.any())).thenReturn(rules(20));
        when(categoryMapper.selectByIds(Mockito.anyCollection())).thenAnswer(inv -> {
            List<Category> cats = new ArrayList<>();
            for (Object idObj : (java.util.Collection<?>) inv.getArgument(0)) {
                Long id = (Long) idObj;
                Category c = new Category();
                c.setId(id);
                c.setName("分类" + id);
                c.setType(1);
                cats.add(c);
            }
            return cats;
        });

        // 备注命中 kw1（第一条即命中）：只需 1 次规则查询 + 1 次分类批量
        Category hit = service.matchByKeyword(10L, "xxx kw1 yyy", 1);

        assertNotNull(hit);
        assertEquals(1L, hit.getId());
        verify(keywordMapper).selectList(Mockito.any());
        verify(categoryMapper, times(1)).selectByIds(Mockito.anyCollection());
        verify(categoryMapper, never()).selectById(anyLong());
    }

    @Test
    void matchByKeyword_deletedCategory_skipped() {
        // 规则引用分类已删（批量查询不含该 id）：该规则跳过继续下一规则，不崩溃
        when(keywordMapper.selectList(Mockito.any())).thenReturn(rules(2));
        when(categoryMapper.selectByIds(Mockito.anyCollection())).thenAnswer(inv -> {
            // 仅返回 id=2 的分类（id=1 已删）
            Category c = new Category();
            c.setId(2L);
            c.setName("分类2");
            c.setType(1);
            return new ArrayList<>(java.util.Collections.singletonList(c));
        });
        Category hit = service.matchByKeyword(10L, "kw1 kw2", 1);

        assertNotNull(hit);
        assertEquals(2L, hit.getId(), "分类已删的规则应跳过，命中后续规则");
    }
}
