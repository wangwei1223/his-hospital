package com.his.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.system.entity.MfaRecovery;
import com.his.system.entity.UserMfa;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public final class MfaMapper {
    private MfaMapper() {}

    @Mapper
    public interface UserMfaMapper extends BaseMapper<UserMfa> {
        /** 占用时间步：只有比上次通过的时间步更新才成功（同一动态码不能用两次）。 */
        @Update("UPDATE sys_user_mfa SET last_step = #{step}, updated_at = CURRENT_TIMESTAMP "
                + "WHERE user_id = #{uid} AND secret_enc IS NOT NULL AND (last_step IS NULL OR last_step < #{step})")
        int claimStep(@Param("uid") long userId, @Param("step") long step);
    }

    @Mapper
    public interface MfaRecoveryMapper extends BaseMapper<MfaRecovery> {
        @Update("UPDATE sys_mfa_recovery SET used_at = CURRENT_TIMESTAMP WHERE id = #{id} AND used_at IS NULL AND revoked_at IS NULL")
        int use(@Param("id") long id);

        @Update("UPDATE sys_mfa_recovery SET revoked_at = CURRENT_TIMESTAMP WHERE user_id = #{uid} AND used_at IS NULL AND revoked_at IS NULL")
        int revokeAll(@Param("uid") long userId);
    }
}
