package com.his.catalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/** 启动时为缺少拼音首码的字典记录（演示数据、SQL 导入）生成拼音。 */
@Component
@Order(10)
public class CatalogPinyinBackfill implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(CatalogPinyinBackfill.class);
    private final List<CatalogService<?>> services;
    private final IcdService icd;

    public CatalogPinyinBackfill(List<CatalogService<?>> services, IcdService icd) { this.services = services; this.icd = icd; }

    @Override
    public void run(ApplicationArguments args) {
        int n = services.stream().mapToInt(CatalogService::backfillPinyin).sum() + icd.backfillPinyin();
        if (n > 0) log.info("Backfilled pinyin for {} catalog rows", n);
    }
}
