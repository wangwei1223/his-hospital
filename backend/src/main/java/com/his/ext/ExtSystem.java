package com.his.ext;

import org.springframework.context.i18n.LocaleContextHolder;

/** 外部系统。一期全部接模拟服务，以后替换传输层接入真实系统。 */
public enum ExtSystem {
    INSURANCE("医保", "Medical Insurance"),
    PAYMENT("移动支付", "Mobile Payment"),
    EINVOICE("数电发票", "Digital E-invoice"),
    LIS("检验系统", "LIS"),
    PACS("影像系统", "PACS");

    private final String zh;
    private final String en;

    ExtSystem(String zh, String en) { this.zh = zh; this.en = en; }

    public String label() { return "en".equals(LocaleContextHolder.getLocale().getLanguage()) ? en : zh; }
}
