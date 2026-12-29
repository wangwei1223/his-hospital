package com.his.sim.exam;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/** LIS/PACS 模拟服务收到的申请（模拟"对方系统"自己的库）。 */
@Data @EqualsAndHashCode(callSuper = true) @TableName("sim_exm_order")
public class SimExamOrder extends BaseEntity {
    public static final String NEW = "NEW", RECEIVED = "RECEIVED", REPORTED = "REPORTED", REJECTED = "REJECTED",
            REVOKED = "REVOKED", CANCELLED = "CANCELLED";

    private String systemCode;
    private String placerNo;
    private String fillerNo;
    private String barcode;
    private String patientNo;
    private String patientName;
    private String sex;
    private String birthDate;
    private String deptName;
    private String doctorName;
    private String specimen;
    private String itemsJson;
    private String status;
    private String statusNote;
    private LocalDateTime dueAt;
    private String pushedStatus;
    private Integer pushAttempts;
    private String reportJson;
    private LocalDateTime receivedAt;
    private LocalDateTime reportedAt;

    @Mapper
    public interface SimExamOrderMapper extends BaseMapper<SimExamOrder> {
        @Select("SELECT COUNT(*) FROM sim_exm_order WHERE filler_no LIKE #{prefix} || '%'")
        long countByPrefix(String prefix);
    }
}
