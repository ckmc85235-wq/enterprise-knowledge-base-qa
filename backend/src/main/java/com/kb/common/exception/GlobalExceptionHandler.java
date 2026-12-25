package com.kb.common.exception;

import cn.hutool.core.util.IdUtil;
import com.kb.common.api.ErrorCode;
import com.kb.common.api.Result;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final String TRACE_ID = "traceId";

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BusinessException e) {
        String traceId = getOrCreateTraceId();
        log.warn("[{}] BusinessException: code={}, msg={}", traceId, e.getCode(), e.getMessage());
        Result<Void> result = Result.error(e.getCode(), e.getMessage());
        result.setTraceId(traceId);
        return ResponseEntity.status(statusOf(e.getCode())).body(result);
    }

    private HttpStatus statusOf(int code) {
        return switch (code) {
            case 503 -> HttpStatus.SERVICE_UNAVAILABLE;
            case 400 -> HttpStatus.BAD_REQUEST;
            case 401 -> HttpStatus.UNAUTHORIZED;
            case 403 -> HttpStatus.FORBIDDEN;
            case 404 -> HttpStatus.NOT_FOUND;
            case 409 -> HttpStatus.CONFLICT;
            case 413 -> HttpStatus.PAYLOAD_TOO_LARGE;
            case 1001, 2001, 4001, 5001 -> HttpStatus.NOT_FOUND;
            case 1002 -> HttpStatus.UNAUTHORIZED;
            case 1003, 3005 -> HttpStatus.CONFLICT;
            case 1004, 4290 -> HttpStatus.TOO_MANY_REQUESTS;
            case 2002 -> HttpStatus.FORBIDDEN;
            case 3001, 3003 -> HttpStatus.BAD_REQUEST;
            case 3002 -> HttpStatus.PAYLOAD_TOO_LARGE;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            BindException.class,
            ConstraintViolationException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class,
            IllegalArgumentException.class
    })
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleValidationException(Exception e) {
        String traceId = getOrCreateTraceId();
        String message = extractValidationMessage(e);
        log.warn("[{}] Validation error: {}", traceId, message);
        Result<Void> result = Result.error(ErrorCode.BAD_REQUEST, message);
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public Result<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        String traceId = getOrCreateTraceId();
        Result<Void> result = Result.error(ErrorCode.METHOD_NOT_ALLOWED, "method not allowed: " + e.getMethod());
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    public Result<Void> handleMediaType(HttpMediaTypeNotSupportedException e) {
        String traceId = getOrCreateTraceId();
        Result<Void> result = Result.error(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "unsupported media type");
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNoResourceFound(NoResourceFoundException e) {
        String traceId = getOrCreateTraceId();
        Result<Void> result = Result.error(ErrorCode.NOT_FOUND, "not found");
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler({MaxUploadSizeExceededException.class, MultipartException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleMaxUploadSize(Exception e) {
        String traceId = getOrCreateTraceId();
        log.warn("[{}] Upload size exceeded", traceId);
        Result<Void> result = Result.error(ErrorCode.BAD_REQUEST, "文件超过 20MB");
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler(java.util.concurrent.RejectedExecutionException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Result<Void> handleRejectedExecution(java.util.concurrent.RejectedExecutionException e) {
        String traceId = getOrCreateTraceId();
        log.warn("[{}] executor queue full: {}", traceId, e.getMessage());
        Result<Void> result = Result.error(ErrorCode.SERVICE_UNAVAILABLE, "解析队列已满，请稍后重试");
        result.setTraceId(traceId);
        return result;
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleException(Exception e) {
        String traceId = getOrCreateTraceId();
        log.error("[{}] Unhandled exception: {}", traceId, e.getClass().getSimpleName(), e);
        Result<Void> result = Result.error(ErrorCode.INTERNAL_ERROR);
        result.setTraceId(traceId);
        return result;
    }

    private String extractValidationMessage(Exception e) {
        if (e instanceof MethodArgumentNotValidException ex) {
            return ex.getBindingResult().getFieldErrors().stream()
                    .map(FieldError::getDefaultMessage)
                    .collect(Collectors.joining("; "));
        }
        if (e instanceof BindException ex) {
            return ex.getBindingResult().getFieldErrors().stream()
                    .map(FieldError::getDefaultMessage)
                    .collect(Collectors.joining("; "));
        }
        if (e instanceof ConstraintViolationException ex) {
            return ex.getConstraintViolations().stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(Collectors.joining("; "));
        }
        if (e instanceof MissingServletRequestParameterException ex) {
            return "missing parameter: " + ex.getParameterName();
        }
        if (e instanceof MethodArgumentTypeMismatchException ex) {
            return "invalid parameter type: " + ex.getName();
        }
        if (e instanceof HttpMessageNotReadableException) {
            return "invalid request body";
        }
        if (e instanceof IllegalArgumentException) {
            // 原文可能含向量维度、文件绝对路径、字段名等内部信息，只进日志
            log.warn("[{}] IllegalArgumentException: {}", getOrCreateTraceId(), e.getMessage());
            return "参数不合法或数据格式错误";
        }
        return "bad request";
    }

    private String getOrCreateTraceId() {
        String traceId = MDC.get(TRACE_ID);
        if (traceId == null || traceId.isEmpty()) {
            traceId = IdUtil.fastSimpleUUID();
            MDC.put(TRACE_ID, traceId);
        }
        return traceId;
    }
}
