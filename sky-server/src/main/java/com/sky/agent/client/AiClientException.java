package com.sky.agent.client;

import lombok.Getter;

/**
 * AI 客户端异常：带错误类型，让上层知道失败原因，也知道该不该重试
 */
@Getter
public class AiClientException extends RuntimeException {

    /** 错误类型 */
    public enum Type {
        TIMEOUT,        // 连接/读取超时 —— 值得重试
        SERVER_ERROR,   // AI 服务 5xx —— 值得重试
        CLIENT_ERROR,   // 请求被拒 4xx（key 错、限流）—— 重试没用
        BAD_RESPONSE    // 响应格式异常 —— 值得重试一次
    }

    private final Type type;

    /** 没有底层异常原因时用这个（例如响应格式不对） */
    public AiClientException(Type type, String message) {
        this(type, message, null);
    }

    public AiClientException(Type type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }

    /** 是否值得重试 */
    public boolean isRetryable() {
        return type == Type.TIMEOUT
                || type == Type.SERVER_ERROR
                || type == Type.BAD_RESPONSE;
    }
}
