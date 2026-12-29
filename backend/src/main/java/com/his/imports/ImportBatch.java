package com.his.imports;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

/** 导入记录：只记录成功提交的批次（失败与校验在审计日志中）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("imp_batch")
public class ImportBatch extends BaseEntity {
    private String typeCode;
    private String fileName;
    private Integer totalRows;
    private Integer createdRows;
    private Integer updatedRows;

    @Mapper
    public interface ImportBatchMapper extends BaseMapper<ImportBatch> {}
}
