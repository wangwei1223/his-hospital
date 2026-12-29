package com.his.sim.einvoice;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 发票模拟服务的发票库（模拟"税务平台"自己的库）。 */
@Data @EqualsAndHashCode(callSuper = true) @TableName("sim_einv")
public class SimEInvoice extends BaseEntity {
    private String reqNo;
    private String invoiceNo;
    /** BLUE / RED */
    private String invoiceType;
    /** ISSUED / RED（蓝票已被红冲） */
    private String status;
    private String origInvoiceNo;
    private String sellerTaxNo;
    private String buyerType;
    private String buyerName;
    private String buyerTaxNo;
    private BigDecimal totalAmount;
    private BigDecimal taxAmount;
    private String itemsJson;
    private String remark;
    private String drawer;
    private String redReason;
    private LocalDateTime issuedAt;

    @Mapper
    public interface SimEInvoiceMapper extends BaseMapper<SimEInvoice> {
        @Select("SELECT COUNT(*) FROM sim_einv WHERE invoice_no LIKE #{prefix} || '%'")
        long countByPrefix(String prefix);
    }
}
