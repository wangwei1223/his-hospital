package com.his.ext;

import com.his.common.exception.BizException;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 外部接口调用失败。uncertain=true 表示超时等"结果未知"的情况：对方可能已经处理，
 * 业务方须先查询确认（或冲正）再决定重试，不能直接按失败处理。
 */
@Getter
public class ExtCallException extends BizException {
    private final ExtSystem system;
    private final String errCode;
    private final String errMsg;
    private final boolean uncertain;

    private ExtCallException(String key, ExtSystem system, String errCode, String errMsg, boolean uncertain, Object... args) {
        super(HttpStatus.BAD_GATEWAY, key, args);
        this.system = system; this.errCode = errCode; this.errMsg = errMsg; this.uncertain = uncertain;
    }

    public static ExtCallException failed(ExtSystem s, String code, String msg) {
        return new ExtCallException("ext.failed", s, code, msg, false, s.label(), code, msg);
    }

    public static ExtCallException timeout(ExtSystem s) {
        return new ExtCallException("ext.timeout", s, "TIMEOUT", null, true, s.label());
    }

    public static ExtCallException notConfigured(ExtSystem s) {
        return new ExtCallException("ext.realNotAvailable", s, "NOT_CONFIGURED", null, false, s.label());
    }
}
