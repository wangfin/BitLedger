package com.bitledger.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.bitledger.pojo.BaseDO;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

/**
 * MyBatis Plus 配置
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 分页插件
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor paginationInnerInterceptor = new PaginationInnerInterceptor(DbType.MYSQL);
        paginationInnerInterceptor.setMaxLimit(1000L);
        interceptor.addInnerInterceptor(paginationInnerInterceptor);
        return interceptor;
    }

    /**
     * 公共字段自动填充：创建时间、更新时间等
     */
    @Bean
    public MetaObjectHandler defaultMetaObjectHandler() {
        return new MetaObjectHandler() {

            @Override
            public void insertFill(MetaObject metaObject) {
                LocalDateTime now = LocalDateTime.now();
                if (metaObject.getOriginalObject() instanceof BaseDO baseDO) {
                    if (baseDO.getCreateTime() == null) {
                        baseDO.setCreateTime(now);
                    }
                    if (baseDO.getUpdateTime() == null) {
                        baseDO.setUpdateTime(now);
                    }
                }
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                if (metaObject.getOriginalObject() instanceof BaseDO baseDO) {
                    baseDO.setUpdateTime(LocalDateTime.now());
                }
            }
        };
    }

}
