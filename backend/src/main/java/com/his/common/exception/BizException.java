package com.his.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * 业务异常。messageKey 对应 messages*.properties 中的键，按请求语言翻译。
 */
@Getter
public class BizException extends RuntimeException {
    private final String messageKey;
    private final transient Object[] args;
    private final HttpStatus status;

    public BizException(String messageKey, Object... args) {
        this(HttpStatus.BAD_REQUEST, messageKey, args);
    }
    public BizException(HttpStatus status, String messageKey, Object... args) {
        super(messageKey);
        this.messageKey = messageKey;
        this.args = args;
        this.status = status;
    }
    public static BizException notFound(String what) { return new BizException(HttpStatus.NOT_FOUND, "error.notFound", what); }
}
