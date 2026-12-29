package com.his.agent.device;

/**
 * 读卡器驱动。读卡器型号待定（SRS 待定事项），确定后按厂家 SDK 增加实现（通常是 Windows DLL，用 JNA 调用）。
 * 无卡、读卡失败抛 {@link com.his.agent.http.ApiError}，错误码 NO_CARD / READ_FAILED。
 */
public interface CardReader {
    String name();

    /** 二代身份证。性别按 GB/T 2261.1（1 男 2 女），民族按 GB 3304 两位数字代码，与 HIS 字典一致。 */
    record IdCard(String name, String genderCode, String ethnicityCode, String birthDate, String address, String idNo,
                  String issuer, String validFrom, String validTo, String photo) {}

    /** 社会保障卡：卡识别码用于医保 1101（就诊凭证类型 03）。 */
    record SsCard(String cardSn, String certNo, String name) {}

    IdCard readIdCard();

    SsCard readSsCard();
}
