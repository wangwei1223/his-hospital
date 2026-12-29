package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** ICD 编码库条目：疾病诊断（ICD-10 国家临床版）或手术操作（ICD-9-CM-3 国家临床版），按编码体系 + 版本区分。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_icd")
public class Icd extends BaseEntity {
    public static final String DIAG = "ICD10-CN", OP = "ICD9CM3-CN";
    public static final String IMPORT = "IMPORT", MANUAL = "MANUAL", DEMO = "DEMO";

    private String codeSystem;
    private String codeVersion;
    private String code;
    private String name;
    private String pinyin;
    /** 仅限性别 1 男 / 2 女，空 = 不限 */
    private String genderLimit;
    private String opType;
    private Integer opLevel;
    private String source;
    private Integer status;
}
