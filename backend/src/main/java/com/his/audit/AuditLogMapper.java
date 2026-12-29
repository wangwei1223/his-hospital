package com.his.audit;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLog> {

    record ChainHead(Long lastSeq, String lastHash, LocalDateTime startedAt) {}

    /** 锁住链头（同一时刻只有一个审计写入能取得序号）。 */
    @Select("SELECT last_seq, last_hash, started_at FROM sys_audit_chain WHERE id = 1 FOR UPDATE")
    ChainHead lockHead();

    @Select("SELECT last_seq, last_hash, started_at FROM sys_audit_chain WHERE id = 1")
    ChainHead head();

    @Update("UPDATE sys_audit_chain SET last_seq = #{seq}, last_hash = #{hash}, updated_at = CURRENT_TIMESTAMP WHERE id = 1")
    int advance(@Param("seq") long seq, @Param("hash") String hash);

    @Select("SELECT * FROM sys_audit_log WHERE chain_seq > #{after} AND chain_seq <= #{upTo} ORDER BY chain_seq LIMIT #{limit}")
    List<AuditLog> chainPage(@Param("after") long after, @Param("upTo") long upTo, @Param("limit") int limit);

    /** 链启用之后写入却没有链字段的日志（绕过应用直接插入）。 */
    @Select("SELECT COUNT(*) FROM sys_audit_log WHERE chain_seq IS NULL AND created_at >= #{since}")
    long unchainedSince(@Param("since") LocalDateTime since);

    @Select("SELECT COUNT(*) FROM sys_audit_log WHERE chain_seq IS NULL")
    long legacyCount();

    @Select("SELECT MIN(created_at) FROM sys_audit_log")
    LocalDateTime oldest();
}
