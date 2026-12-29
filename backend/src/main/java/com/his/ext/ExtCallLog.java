package com.his.ext;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

/** 接口调用日志：每次与外部系统的往来报文（敏感字段已脱敏）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ext_call_log")
public class ExtCallLog extends BaseEntity {
    private String systemCode;
    /** OUT 我方调用 / IN 对方回调 */
    private String direction;
    private String interfaceCode;
    private String bizType;
    private String bizKey;
    private String msgId;
    private Integer success;
    private String errCode;
    private String errMsg;
    private Integer durationMs;
    private String requestBody;
    private String responseBody;

    @Mapper
    public interface ExtCallLogMapper extends BaseMapper<ExtCallLog> {}
}
