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
 * Holds every discovered provider together with the settings that apply to it.
 *
 * <p>Registration keeps the first provider for a given id and only warns about later ones, so
 * the result does not depend on class-loading order. Disabled providers stay in the registry:
 * the {@code providers} command hides them, while a call that names one gets
 * {@code PROVIDER_DISABLED}.
 */
public final class ProviderRegistry {

    private static final Pattern SECRET_KEY = Pattern.compile("(?i)(key|token|secret|password)");

    private static final String MASK = "***";

    private static final Logger LOG = LoggerFactory.getLogger(ProviderRegistry.class);

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /**
     * Registers a provider.
     *
     * @param provider the provider instance
     * @param settings configuration for this id; {@code null} means {@link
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
     * Looks a provider up by id.
     *
     * @return the provider even when it is disabled; the caller decides what to do with it
     */
    public Optional<RegisteredProvider> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        Entry entry = entries.get(id);
        return entry == null ? Optional.empty() : Optional.of(entry.registered());
    }

    /** Providers that may be called, in registration order. */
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

    /** A registered provider with the settings the core applies to it. */
    public record RegisteredProvider(LlmProvider provider, boolean enabled, Map<String, String> options) {
    }
}
