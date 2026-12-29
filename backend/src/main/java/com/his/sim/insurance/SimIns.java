package com.his.sim.insurance;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 医保模拟服务的数据（模拟"医保端"自己的库，与院内业务表无关；数据均为虚构）。 */
public final class SimIns {
    private SimIns() {}

    /** 模拟参保人。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_ins_person")
    public static class Person extends BaseEntity {
        private String psnNo;
        private String certno;
        private String cardSn;
        private String ecardNo;
        private String psnName;
        private String gend;
        private LocalDate brdy;
        private String insutype;
        private String psnType;
        private String insuplcAdmdvs;
        private String empName;
        private BigDecimal acctBalc;
        /** 1 正常 / 2 暂停 */
        private String insuStas;
        private Integer accYear;
        private BigDecimal accDedc;
        private BigDecimal accPool;
        private String remark;
    }

    /** 医保目录（模拟）：等级 01 甲 / 02 乙 / 03 丙，自付比例，限价。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_ins_catalog")
    public static class CatalogItem extends BaseEntity {
        private String medListCodg;
        private String name;
        private String listType;
        private String chrgitmLv;
        private BigDecimal selfpayProp;
        private BigDecimal pricUplmtAmt;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_ins_visit")
    public static class Visit extends BaseEntity {
        private String mdtrtId;
        private String psnNo;
        private String insutype;
        private String iptOtpNo;
        private LocalDateTime begntime;
        /** 1 有效 / 0 已撤销 */
        private Integer stas;
        /** 11 普通门诊 / 21 普通住院 */
        private String medType;
        /** 出院时间（2402） */
        private LocalDateTime endtime;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_ins_fee")
    public static class Fee extends BaseEntity {
        private String mdtrtId;
        private String psnNo;
        private String chrgBchno;
        private String feedetlSn;
        private String medListCodg;
        private String medinsListCodg;
        private BigDecimal cnt;
        private BigDecimal pric;
        private BigDecimal amt;
        private String chrgitmLv;
        private BigDecimal selfpayProp;
        private BigDecimal pricUplmtAmt;
        private BigDecimal fulamtOwnpay;
        private BigDecimal overlmt;
        private BigDecimal preselfpay;
        private BigDecimal inscp;
        private String setlId;
        private Integer stas;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("sim_ins_setl")
    public static class Settle extends BaseEntity {
        private String setlId;
        private String mdtrtId;
        private String psnNo;
        private String insutype;
        private String chrgBchno;
        private BigDecimal medfeeSumamt;
        private BigDecimal fulamtOwnpayAmt;
        private BigDecimal overlmtSelfpay;
        private BigDecimal preselfpayAmt;
        private BigDecimal inscpScpAmt;
        private BigDecimal actPayDedc;
        private BigDecimal hifpPay;
        private BigDecimal poolPropSelfpay;
        private BigDecimal fundPaySumamt;
        private BigDecimal psnPartAmt;
        private BigDecimal acctPay;
        private BigDecimal psnCashPay;
        private BigDecimal balc;
        private LocalDateTime setlTime;
        /** 0 正常 / 1 已冲销（原结算）/ 2 冲销记录 */
        private String refdSetlFlag;
        private String origSetlId;
    }

    @Mapper public interface PersonMapper extends BaseMapper<Person> {}
    @Mapper public interface CatalogMapper extends BaseMapper<CatalogItem> {}
    @Mapper public interface VisitMapper extends BaseMapper<Visit> {}
    @Mapper public interface FeeMapper extends BaseMapper<Fee> {}
    @Mapper public interface SettleMapper extends BaseMapper<Settle> {}
}
