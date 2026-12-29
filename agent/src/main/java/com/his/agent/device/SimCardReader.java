package com.his.agent.device;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 模拟读卡器：依次返回虚构人员，与 HIS 医保模拟服务的参保人员一致，
 * 便于演练"读身份证建档 → 医保读卡 → 1101 查询"的完整流程。身份证号只有校验位合法，不对应真实个人。
 */
public class SimCardReader implements CardReader {
    private static final List<IdCard> PEOPLE = List.of(
            new IdCard("张建国", "1", "01", "1975-03-12", "示例省示例市示例区示例路 1 号", "44030519750312901X", "示例市公安局示例分局", "2020-03-12", "2040-03-12", null),
            new IdCard("李秀英", "2", "01", "1955-08-20", "示例省示例市示例区示例路 2 号", "440305195508209028", "示例市公安局示例分局", "2015-08-20", "长期", null),
            new IdCard("王小明", "1", "03", "1990-11-05", "示例省示例市示例区示例路 3 号", "440305199011059130", "示例市公安局示例分局", "2018-11-05", "2038-11-05", null),
            new IdCard("陈思琪", "2", "01", "2012-06-18", "示例省示例市示例区示例路 4 号", "440305201206189242", "示例市公安局示例分局", "2022-06-18", "2027-06-18", null),
            new IdCard("刘志强", "1", "08", "1982-01-30", "示例省示例市示例区示例路 5 号", "440305198201309351", "示例市公安局示例分局", "2019-01-30", "2039-01-30", null),
            new IdCard("赵敏", "2", "01", "1988-04-09", "示例省示例市示例区示例路 6 号", "440305198804099461", "示例市公安局示例分局", "2021-04-09", "2041-04-09", null));
    private final AtomicInteger next = new AtomicInteger();

    @Override public String name() { return "SIM"; }

    private int take() { return Math.floorMod(next.getAndIncrement(), PEOPLE.size()); }

    @Override public IdCard readIdCard() { return PEOPLE.get(take()); }

    @Override public SsCard readSsCard() {
        int i = take();
        IdCard p = PEOPLE.get(i);
        return new SsCard(String.format("SIMCARD%06d", i + 1), p.idNo(), p.name());
    }
}
