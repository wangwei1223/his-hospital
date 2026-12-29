package com.his.common.api;

/** 统一响应体：code=0 表示成功，其余为业务错误码。 */
public record ApiResult<T>(int code, String message, T data) {
    public static <T> ApiResult<T> ok(T data) { return new ApiResult<>(0, "OK", data); }
    public static ApiResult<Void> ok() { return new ApiResult<>(0, "OK", null); }
    public static <T> ApiResult<T> fail(int code, String message) { return new ApiResult<>(code, message, null); }
}
