package com.bitledger.utils;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 对象工具类
 */
public class BeanUtils {

    private BeanUtils() {
    }

    /**
     * 将对象转换成目标类型
     */
    public static <T> T toBean(Object source, Class<T> targetClass) {
        return BeanUtil.toBean(source, targetClass);
    }

    /**
     * 将集合转换成目标类型集合
     */
    public static <T> List<T> toBeanList(Collection<?> sourceList, Class<T> targetClass) {
        if (CollUtil.isEmpty(sourceList)) {
            return new ArrayList<>();
        }
        List<T> result = new ArrayList<>(sourceList.size());
        for (Object source : sourceList) {
            result.add(toBean(source, targetClass));
        }
        return result;
    }

    /**
     * 将分页结果转换成目标类型分页结果
     */
    public static <T> PageResult<T> toBean(PageResult<?> source, Class<T> targetClass) {
        if (source == null) {
            return null;
        }
        return new PageResult<>(toBeanList(source.getList(), targetClass), source.getTotal());
    }

}
