package com.his.sim;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

/** 模拟服务参数（覆盖默认值）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sim_setting")
public class SimSetting extends BaseEntity {
    private String systemCode;
    private String settingKey;
    private String settingValue;

    @Mapper
    public interface SimSettingMapper extends BaseMapper<SimSetting> {}
}
