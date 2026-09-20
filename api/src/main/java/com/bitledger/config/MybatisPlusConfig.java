package com.bitledger.config;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.bitledger.pojo.BaseDO;
import com.bitledger.service.LoginUserContext;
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
                    // 填充创建者（未登录时保持空串兜底）
                    String username = LoginUserContext.getUsername();
                    if (StrUtil.isNotBlank(username) && baseDO.getCreator() == null) {
                        baseDO.setCreator(username);
                    }
                    if (StrUtil.isNotBlank(username) && baseDO.getUpdater() == null) {
                        baseDO.setUpdater(username);
                    }
                }
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                if (metaObject.getOriginalObject() instanceof BaseDO baseDO) {
                    baseDO.setUpdateTime(LocalDateTime.now());
                    // 填充更新者（未登录时保持空串兜底）
                    String username = LoginUserContext.getUsername();
                    if (StrUtil.isNotBlank(username)) {
                        baseDO.setUpdater(username);
                    }
                }
            }
        };
    }

}
