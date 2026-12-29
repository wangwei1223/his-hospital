package com.his.sim;

import com.his.ext.ExtSystem;

/** 一个外部系统的模拟服务：按接口编码处理请求报文、返回应答报文。 */
public interface Simulator {
    ExtSystem system();

    String handle(String interfaceCode, String requestBody);

    /** 注入故障时返回的错误应答（格式与该系统一致）。 */
    String errorResponse(String requestBody, String code, String message);
}
