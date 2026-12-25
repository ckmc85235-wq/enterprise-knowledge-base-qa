package com.kb.common.api;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum ErrorCode {

    SUCCESS(0, "success"),
    BAD_REQUEST(400, "bad request"),
    UNAUTHORIZED(401, "unauthorized"),
    FORBIDDEN(403, "forbidden"),
    NOT_FOUND(404, "not found"),
    METHOD_NOT_ALLOWED(405, "method not allowed"),
    UNSUPPORTED_MEDIA_TYPE(415, "unsupported media type"),
    INTERNAL_ERROR(500, "internal server error"),
    SERVICE_UNAVAILABLE(503, "service temporarily unavailable"),

    USER_NOT_FOUND(1001, "user not found"),
    WRONG_PASSWORD(1002, "wrong password"),
    USERNAME_EXISTS(1003, "username already exists"),
    LOGIN_LOCKED(1004, "login locked"),

    KB_NOT_FOUND(2001, "knowledge base not found"),
    KB_NO_PERMISSION(2002, "没有该知识库的访问权限"),

    FILE_TYPE_NOT_ALLOWED(3001, "file type not allowed"),
    FILE_TOO_LARGE(3002, "file too large"),
    FILE_MAGIC_MISMATCH(3003, "file magic mismatch"),
    FILE_UPLOAD_FAILED(3004, "file upload failed"),
    FILE_DUPLICATED(3005, "file duplicated in this kb"),

    DOC_NOT_FOUND(4001, "document not found"),
    DOC_PARSE_FAILED(4002, "document parse failed"),

    SESSION_NOT_FOUND(5001, "session not found"),
    RATE_LIMITED(4290, "too many requests");

    private final int code;
    private final String message;
}
