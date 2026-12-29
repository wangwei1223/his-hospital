package com.his.common.seq;

import com.his.common.tx.DryRun;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

/**
 * 编号生成：病历号、工号、院内码等。独立事务，编号一经发放不回收、不复用。
 * 例外：导入校验（{@link DryRun}）时随当前事务回滚，校验不消耗编号。
 */
@Service
public class SeqService {
    public static final String PATIENT_NO = "PATIENT_NO";
    public static final String STAFF_CODE = "STAFF_CODE";
    public static final String DEPT_CODE = "DEPT_CODE";

    private final SeqMapper mapper;
    private final TransactionTemplate newTx;

    public SeqService(SeqMapper mapper, PlatformTransactionManager tm) {
        this.mapper = mapper;
        this.newTx = new TransactionTemplate(tm);
        this.newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public String next(String name) {
        Map<String, Object> r = DryRun.active() ? mapper.next(name) : newTx.execute(s -> mapper.next(name));
        if (r == null) throw new IllegalStateException("Unknown sequence: " + name);
        String prefix = (String) r.get("prefix");
        long value = ((Number) r.get("cur_value")).longValue();
        int width = ((Number) r.get("width")).intValue();
        return prefix + String.format("%0" + width + "d", value);
    }
}
