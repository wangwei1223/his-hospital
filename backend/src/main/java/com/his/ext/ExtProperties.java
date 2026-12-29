package com.his.ext;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * 外部接口配置。mode：SIM 模拟服务（一期默认）/ REAL 真实接口（尚未实现，配置后调用会报错）。
 * 机构编码、商户号、密钥等生产值通过环境变量提供。
 */
@ConfigurationProperties(prefix = "his.ext")
public record ExtProperties(Map<ExtSystem, String> mode, Insurance insurance, Payment payment, EInvoice einvoice) {

    /**
     * @param fixmedinsCode   定点医药机构编号（12 位，如 H44030500001）
     * @param mdtrtAreaAdmvs  就医地医保区划（6 位）
     * @param infver          接口版本号
     */
    public record Insurance(String fixmedinsCode, String fixmedinsName, String mdtrtAreaAdmvs, String infver) {}

    /** @param key 报文签名密钥（HMAC-SM3）；模拟模式未配置时每次启动随机生成 */
    public record Payment(String merchantId, String key) {}

    /** @param key 报文签名密钥；模拟模式未配置时每次启动随机生成 */
    public record EInvoice(String appId, String key, String sellerName, String sellerTaxNo) {}

    public boolean isSim(ExtSystem s) {
        return mode == null || !"REAL".equalsIgnoreCase(mode.getOrDefault(s, "SIM"));
    }
}
