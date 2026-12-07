package io.llmgw.core.loader;

import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 保存所有已发现的 Provider，以及分别适用于它们的配置。
 *
 * <p>注册时同一个 id 只保留第一个 Provider，后续的仅记录警告，因此结果不依赖类加载顺序。
 * 被禁用的 Provider 仍留在注册表中：{@code providers} 命令不会显示它们，而点名调用它们
 * 会得到 {@code PROVIDER_DISABLED}。
 */
public final class ProviderRegistry {

    private static final Pattern SECRET_KEY = Pattern.compile("(?i)(key|token|secret|password)");

    private static final String MASK = "***";

    private static final Logger LOG = LoggerFactory.getLogger(ProviderRegistry.class);

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /**
     * 注册一个 Provider。
     *
     * @param provider Provider 实例
     * @param settings 该 id 的配置；{@code null} 表示使用 {@link
     *                 GatewayConfig.ProviderSettings#DEFAULT}
     */
    public void register(LlmProvider provider, GatewayConfig.ProviderSettings settings) {
        if (provider == null) {
            return;
        }
        ProviderInfo info;
        try {
            info = provider.info();
        } catch (RuntimeException e) {
            LOG.warn("provider {} cannot describe itself and was not registered: {}",
                    provider.getClass().getName(), e.toString());
            return;
        }
        if (info == null || info.id() == null || info.id().isBlank()) {
            LOG.warn("provider {} has no id and was not registered", provider.getClass().getName());
            return;
        }
        String id = info.id();
        GatewayConfig.ProviderSettings effective =
                settings == null ? GatewayConfig.ProviderSettings.DEFAULT : settings;
        Map<String, String> options = effective.options() == null ? Map.of() : effective.options();
        RegisteredProvider registered = new RegisteredProvider(provider, effective.enabled(), options);
        Entry previous = entries.putIfAbsent(id, new Entry(registered, redact(info)));
        if (previous != null) {
            LOG.warn("provider id '{}' from {} ignored: already registered by {}", id,
                    provider.getClass().getName(), previous.registered().provider().getClass().getName());
        }
    }

    /**
     * 按 id 查找 Provider。
     *
     * @return 即使该 Provider 已被禁用也会返回；怎么处理由调用方决定
     */
    public Optional<RegisteredProvider> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        Entry entry = entries.get(id);
        return entry == null ? Optional.empty() : Optional.of(entry.registered());
    }

    /** 允许调用的 Provider，按注册顺序排列。 */
    public List<ProviderInfo> listEnabled() {
        List<ProviderInfo> result = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.registered().enabled()) {
                result.add(entry.info());
            }
        }
        return List.copyOf(result);
    }

    private static ProviderInfo redact(ProviderInfo info) {
        Map<String, String> config = info.config() == null ? Map.of() : info.config();
        Map<String, String> redacted = new LinkedHashMap<>();
        config.forEach((key, value) -> {
            boolean secret = key != null && SECRET_KEY.matcher(key).find();
            redacted.put(key, secret ? MASK : value);
        });
        Set<String> capabilities = info.capabilities() == null ? Set.of() : info.capabilities();
        return new ProviderInfo(info.id(), info.displayName(), info.spiVersion(),
                Collections.unmodifiableSet(capabilities),
                Collections.unmodifiableMap(redacted));
    }

    private record Entry(RegisteredProvider registered, ProviderInfo info) {
    }

    /** 已注册的 Provider 及核心层施加给它的配置。 */
    public record RegisteredProvider(LlmProvider provider, boolean enabled, Map<String, String> options) {
    }
}
