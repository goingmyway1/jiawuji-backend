package com.jiawuji.common.web;

import org.slf4j.MDC;

/** 请求链路追踪 ID，贯穿日志与响应，便于排查。 */
public final class TraceId {

    public static final String MDC_KEY = "traceId";
    public static final String HEADER = "X-Trace-Id";

    private TraceId() {
    }

    public static String current() {
        String value = MDC.get(MDC_KEY);
        return value == null ? "" : value;
    }
}
