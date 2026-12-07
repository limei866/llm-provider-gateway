package io.llmgw.spi;

/** 网关对外暴露的全部错误分类。每个分类对应一个 CLI 退出码。 */
public enum ErrorCode {
    INVALID_REQUEST,
    PROVIDER_NOT_FOUND,
    PROVIDER_DISABLED,
    TIMEOUT,
    UPSTREAM_ERROR,
    INVALID_RESPONSE,
    CONFIG_INVALID,
    INTERNAL
}
