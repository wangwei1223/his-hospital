package com.his.ext;

/**
 * 传输层：把请求报文送到外部系统并取回应答报文。
 * 一期实现为模拟服务（进程内），接入真实系统时替换为 HTTP 等实现，报文组装与解析代码不变。
 */
public interface ExtTransport {
    /** 超时等结果未知的情况抛 {@link TimeoutException}。 */
    String send(ExtSystem system, String interfaceCode, String requestBody);

    /** 传输超时：对方可能已经处理。 */
    class TimeoutException extends RuntimeException {
        public TimeoutException() { super("timeout", null, false, false); }
    }
}
