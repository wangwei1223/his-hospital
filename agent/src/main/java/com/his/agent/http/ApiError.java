package com.his.agent.http;

/** 返回给浏览器的错误：HTTP 状态、错误码（前端按码判断，如 NO_PRINTER 回退到浏览器打印）、说明。 */
public class ApiError extends RuntimeException {
    public final int status;
    public final String code;

    public ApiError(int status, String code, String message) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
    }
}
