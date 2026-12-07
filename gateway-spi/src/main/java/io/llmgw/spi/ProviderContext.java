package io.llmgw.spi;

import java.time.Duration;
import java.util.Map;

/**
 * 每次调用传给 provider 的上下文。provider 必须遵守 {@link #remainingTimeout()}，
 * 且绝不能直接写 stdout；请改用 {@link #log(String)}。
 */
public interface ProviderContext {

    /** 本次调用剩余的时间预算；provider 应将其作为自己的网络 timeout。 */
    Duration remainingTimeout();

    String requestId();

    /** 当前 provider 实例的只读配置项。 */
    Map<String, String> settings();

    /** 输出结构化日志；core 会将其写入 stderr。 */
    void log(String message);
}
