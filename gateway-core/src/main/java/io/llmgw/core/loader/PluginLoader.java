package io.llmgw.core.loader;

import io.llmgw.spi.GatewayException;
import io.llmgw.spi.LlmProvider;
import io.llmgw.spi.ProviderInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.stream.Stream;

/**
 * Finds {@link LlmProvider} implementations in two places: the application class path
 * (built-in providers, shipped with the gateway) and {@code plugins/*.jar} (extensions).
 *
 * <p>Discovery never aborts startup. A broken jar, a missing service file or a provider that
 * throws while describing itself is logged and skipped, and the remaining providers stay
 * usable. Jar files are visited in file-name order so that the outcome is reproducible.
 */
public final class PluginLoader implements AutoCloseable {

    /** Provider SPI major version understood by this build. */
    public static final String SUPPORTED_SPI_MAJOR = "1";

    private static final String BUILT_IN_SOURCE = "builtin";

    private static final Logger LOG = LoggerFactory.getLogger(PluginLoader.class);

    private final List<URLClassLoader> openLoaders = new ArrayList<>();

    /**
     * Discovers every usable provider.
     *
     * @param pluginsDir directory scanned for extension jars; may be missing
     * @return providers in registration order: built-ins first, then jars by file name
     * @throws GatewayException kept for the published contract; loading problems are warnings
     */
    public List<DiscoveredProvider> load(Path pluginsDir) throws GatewayException {
        List<DiscoveredProvider> discovered = new ArrayList<>();
        discovered.addAll(loadBuiltIns());
        discovered.addAll(loadPlugins(pluginsDir));
        return discovered;
    }

    private List<DiscoveredProvider> loadBuiltIns() {
        List<DiscoveredProvider> result = new ArrayList<>();
        ServiceLoader<LlmProvider> services = ServiceLoader.load(LlmProvider.class, appClassLoader());
        try {
            for (LlmProvider provider : services) {
                addIfSupported(provider, BUILT_IN_SOURCE, result);
            }
        } catch (ServiceConfigurationError e) {
            LOG.warn("built-in provider discovery stopped early: {}", e.getMessage());
        }
        return result;
    }

    private List<DiscoveredProvider> loadPlugins(Path pluginsDir) {
        List<DiscoveredProvider> result = new ArrayList<>();
        if (pluginsDir == null) {
            LOG.info("no plugins directory configured, only built-in providers are available");
            return result;
        }
        if (!Files.isDirectory(pluginsDir)) {
            LOG.info("plugins directory {} does not exist, only built-in providers are available",
                    pluginsDir.toAbsolutePath());
            return result;
        }
        List<Path> jars;
        try (Stream<Path> files = Files.list(pluginsDir)) {
            jars = files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            LOG.warn("cannot list plugins directory {}: {}", pluginsDir.toAbsolutePath(), e.getMessage());
            return result;
        }
        for (Path jar : jars) {
            result.addAll(loadJar(jar));
        }
        return result;
    }

    private List<DiscoveredProvider> loadJar(Path jar) {
        List<DiscoveredProvider> result = new ArrayList<>();
        URLClassLoader loader;
        try {
            loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, appClassLoader());
        } catch (IOException e) {
            LOG.warn("cannot open plugin jar {}: {}", jar.getFileName(), e.getMessage());
            return result;
        }
        String source = jar.getFileName().toString();
        ServiceLoader<LlmProvider> services = ServiceLoader.load(LlmProvider.class, loader);
        Iterator<LlmProvider> iterator = services.iterator();
        try {
            while (iterator.hasNext()) {
                LlmProvider provider = iterator.next();
                if (provider.getClass().getClassLoader() != loader) {
                    // ServiceLoader also reports the parent class path; those providers were
                    // already collected by the built-in pass.
                    continue;
                }
                addIfSupported(provider, source, result);
            }
        } catch (ServiceConfigurationError e) {
            LOG.warn("plugin jar {} was skipped: {}", source, e.getMessage());
        } catch (ClassCastException e) {
            LOG.warn("plugin jar {} bundles its own gateway-spi classes and was skipped; "
                    + "depend on gateway-spi with scope provided", source);
        }
        if (result.isEmpty()) {
            LOG.info("plugin jar {} does not provide any usable provider", source);
            closeQuietly(loader);
            return result;
        }
        // Keep the loader open until close(): a provider may still load classes during a call.
        openLoaders.add(loader);
        return result;
    }

    private void addIfSupported(LlmProvider provider, String source, List<DiscoveredProvider> result) {
        if (provider == null) {
            return;
        }
        ProviderInfo info;
        try {
            info = provider.info();
        } catch (RuntimeException e) {
            LOG.warn("provider from {} cannot describe itself and was skipped: {}", source, e.toString());
            return;
        }
        if (info == null || info.id() == null || info.id().isBlank()) {
            LOG.warn("provider from {} returned an invalid info (missing id) and was skipped", source);
            return;
        }
        if (!SUPPORTED_SPI_MAJOR.equals(majorVersion(info.spiVersion()))) {
            LOG.warn("provider '{}' from {} declares SPI version '{}', this build supports {}, skipped",
                    info.id(), source, info.spiVersion(), SUPPORTED_SPI_MAJOR);
            return;
        }
        LOG.debug("discovered provider '{}' from {}", info.id(), source);
        result.add(new DiscoveredProvider(provider, source));
    }

    private static String majorVersion(String spiVersion) {
        if (spiVersion == null) {
            return "";
        }
        int dot = spiVersion.indexOf('.');
        return (dot < 0 ? spiVersion : spiVersion.substring(0, dot)).trim();
    }

    private static ClassLoader appClassLoader() {
        ClassLoader loader = LlmProvider.class.getClassLoader();
        return loader == null ? PluginLoader.class.getClassLoader() : loader;
    }

    /** Releases the jar file handles kept open for extension class loading. */
    @Override
    public void close() {
        for (URLClassLoader loader : openLoaders) {
            closeQuietly(loader);
        }
        openLoaders.clear();
    }

    private static void closeQuietly(URLClassLoader loader) {
        try {
            loader.close();
        } catch (IOException e) {
            LOG.warn("cannot close plugin class loader: {}", e.getMessage());
        }
    }

    /** A provider found during discovery together with where it came from. */
    public record DiscoveredProvider(LlmProvider provider, String source) {
    }
}
