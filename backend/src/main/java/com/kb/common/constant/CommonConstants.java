package com.kb.common.constant;

public class CommonConstants {

    private CommonConstants() {}

    public static final String TRACE_ID = "traceId";

    public static final String AUTH_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";

    public static final String USER_ID = "userId";
    public static final String USER_NAME = "userName";
    public static final String USER_ROLE = "userRole";

    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_KB_ADMIN = "KB_ADMIN";
    public static final String ROLE_USER = "USER";

    public static final String DEFAULT_BUCKET = "kb-documents";
    public static final long MAX_FILE_SIZE = 20 * 1024 * 1024L;
}
