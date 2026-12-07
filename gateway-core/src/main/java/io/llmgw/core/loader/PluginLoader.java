package io.llmgw.core.loader;

import io.llmgw.spi.LlmProvider;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import org.slf4j.LoggerFactory;

/** Owns plugin class loaders for the entire gateway lifetime. */
public final class PluginLoader implements AutoCloseable {
    private final List<URLClassLoader> loaders = new ArrayList<>();

    public List<LlmProvider> load(Path directory) throws IOException {
        List<LlmProvider> result = new ArrayList<>();
        discover(LlmProvider.class.getClassLoader(), result, false);
        if (Files.isDirectory(directory)) {
            try (var files = Files.list(directory)) {
                for (Path jar : files.filter(p -> p.toString().endsWith(".jar")).sorted().toList()) {
                    URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()},
                            LlmProvider.class.getClassLoader());
                    loaders.add(loader);
                    discover(loader, result, true);
                }
            }
        }
        return result;
    }

    private void discover(ClassLoader loader, List<LlmProvider> result, boolean plugin) {
        Iterator<LlmProvider> iterator = ServiceLoader.load(LlmProvider.class, loader).iterator();
        while (true) {
            try {
                if (!iterator.hasNext()) {
                    return;
                }
                LlmProvider provider = iterator.next();
                if (!plugin || provider.getClass().getClassLoader() == loader) {
                    result.add(provider);
                }
            } catch (ServiceConfigurationError | LinkageError | RuntimeException e) {
                LoggerFactory.getLogger(PluginLoader.class).warn("Skipping broken provider: {}", e.toString());
            }
        }
    }

    @Override
    public void close() throws IOException {
        for (URLClassLoader loader : loaders) {
            loader.close();
        }
    }
}
