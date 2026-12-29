package com.his.common.exception;

import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    private final Messages messages;
    public GlobalExceptionHandler(Messages messages) { this.messages = messages; }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResult<Void>> biz(BizException e) {
        return ResponseEntity.status(e.getStatus())
                .body(ApiResult.fail(e.getStatus().value(), messages.get(e.getMessageKey(), e.getArgs())));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResult<Void>> invalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField).distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResult.fail(400, messages.get("error.validation", msg)));
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<ApiResult<Void>> denied(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResult.fail(403, messages.get("error.forbidden")));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResult<Void>> duplicate(DuplicateKeyException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResult.fail(409, messages.get("error.duplicate")));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResult<Void>> tooLarge(Exception e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResult.fail(413, messages.get("import.fileTooLarge", 5)));
    }

    /** 请求体格式错误、参数类型不对、缺少必填参数：属于客户端错误，返回 400 而不是 500。 */
    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    public ResponseEntity<ApiResult<Void>> badRequest(Exception e) {
        log.debug("Bad request: {}", e.getMessage());
        String what = e instanceof org.springframework.web.method.annotation.MethodArgumentTypeMismatchException m ? m.getName()
                : e instanceof org.springframework.web.bind.MissingServletRequestParameterException p ? p.getParameterName() : "request";
        return ResponseEntity.badRequest().body(ApiResult.fail(400, messages.get("error.validation", what)));
    }

    /** 接口地址不存在：404（不记错误日志）。 */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ApiResult<Void>> noRoute(Exception e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResult.fail(404, messages.get("error.noRoute")));
    }

    /** 请求方法不支持：405。 */
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResult<Void>> badMethod(org.springframework.web.HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(ApiResult.fail(405, messages.get("error.methodNotAllowed", e.getMethod())));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResult<Void>> other(Exception e) {
        log.error("Unhandled error", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiResult.fail(500, messages.get("error.internal")));
    }
}
