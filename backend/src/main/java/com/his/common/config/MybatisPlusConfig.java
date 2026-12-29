package com.his.common.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.his.security.CurrentUser;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

@Configuration
public class MybatisPlusConfig {

    /** 默认机构 ID（单机构部署）。 */
    public static final long DEFAULT_ORG_ID = 1L;

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor i = new MybatisPlusInterceptor();
        // 人大金仓兼容 PostgreSQL 方言
        i.addInnerInterceptor(new PaginationInnerInterceptor(DbType.POSTGRE_SQL));
        i.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return i;
    }

    /** 自动填充机构、创建人、修改人、时间。 */
    @Bean
    public MetaObjectHandler auditFieldHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject m) {
                LocalDateTime now = LocalDateTime.now();
                Long uid = CurrentUser.idOrNull();
                strictInsertFill(m, "orgId", Long.class, CurrentUser.orgIdOr(DEFAULT_ORG_ID));
                strictInsertFill(m, "createdBy", Long.class, uid);
                strictInsertFill(m, "createdAt", LocalDateTime.class, now);
                strictInsertFill(m, "updatedBy", Long.class, uid);
                strictInsertFill(m, "updatedAt", LocalDateTime.class, now);
                strictInsertFill(m, "deleted", Integer.class, 0);
                strictInsertFill(m, "version", Integer.class, 0);
            }
            @Override
            public void updateFill(MetaObject m) {
                // 强制覆盖：实体从库中读出时这两个字段已有旧值
                setFieldValByName("updatedAt", LocalDateTime.now(), m);
                setFieldValByName("updatedBy", CurrentUser.idOrNull(), m);
            }
        };
    }
}
