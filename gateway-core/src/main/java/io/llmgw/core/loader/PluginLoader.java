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
 * 在两个位置查找 {@link LlmProvider} 实现：应用 classpath（内置 Provider，随网关一起发布）
 * 和 {@code plugins/*.jar}（扩展插件）。
 *
 * <p>发现过程绝不会中断启动。损坏的 jar、缺失的 service 文件、或在描述自身时抛异常的
 * Provider 都只记录日志并跳过，其余 Provider 仍可正常使用。jar 文件按文件名顺序遍历，
 * 以保证结果可复现。
 */
public final class PluginLoader implements AutoCloseable {

    /** 本构建能识别的 Provider SPI 主版本。 */
    public static final String SUPPORTED_SPI_MAJOR = "1";

    private static final String BUILT_IN_SOURCE = "builtin";

    private static final Logger LOG = LoggerFactory.getLogger(PluginLoader.class);

    private final List<URLClassLoader> openLoaders = new ArrayList<>();

    /**
     * 发现所有可用的 Provider。
     *
     * @param pluginsDir 扫描扩展 jar 的目录；可以不存在
     * @return 按注册顺序返回的 Provider：先内置，再按文件名排列的 jar
     * @throws GatewayException 仅作为对外契约保留；加载问题只记为警告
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
                    // ServiceLoader 也会报告父 classpath 上的 Provider，
                    // 这些已在内置扫描阶段收集过了。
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
        // 保持 loader 打开直到 close()：Provider 在调用过程中仍可能加载类。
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

    /** 释放为扩展类加载而保持打开的 jar 文件句柄。 */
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

    /** 发现阶段找到的一个 Provider，以及它的来源。 */
    public record DiscoveredProvider(LlmProvider provider, String source) {
    }
}
