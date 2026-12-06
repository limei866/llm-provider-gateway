package io.llmgw.core.loader;

import io.llmgw.core.loader.PluginLoader.DiscoveredProvider;
import io.llmgw.core.testsupport.PluginJarBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PluginLoaderTest {

    @TempDir
    Path tempDir;

    private Path pluginsDir() throws IOException {
        return Files.createDirectories(tempDir.resolve("plugins"));
    }

    private static List<String> ids(List<DiscoveredProvider> discovered) {
        return discovered.stream().map(entry -> entry.provider().info().id()).toList();
    }

    @Test
    void missingPluginsDirectory_stillLoadsBuiltIns() throws Exception {
        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(tempDir.resolve("no-such-dir"));

            assertThat(ids(discovered)).containsExactly("builtin-test");
            assertThat(discovered.get(0).source()).isEqualTo("builtin");
        }
    }

    @Test
    void unsupportedSpiVersion_isSkipped() throws Exception {
        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(tempDir.resolve("no-such-dir"));

            assertThat(ids(discovered)).doesNotContain("wrong-version");
        }
    }

    @Test
    void pluginJar_isDiscoveredAfterBuiltIns() throws Exception {
        Path plugins = pluginsDir();
        Path jar = PluginJarBuilder.providerJar(tempDir, "echo.jar", "jar-echo", "1");
        Files.copy(jar, plugins.resolve("echo-plugin.jar"));

        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(plugins);

            assertThat(ids(discovered)).containsExactly("builtin-test", "jar-echo");
            assertThat(discovered.get(1).source()).isEqualTo("echo-plugin.jar");
        }
    }

    @Test
    void corruptJar_isSkippedWithoutFailingStartup() throws Exception {
        Path plugins = pluginsDir();
        Path corrupt = PluginJarBuilder.corruptJar(tempDir, "broken.jar");
        Files.copy(corrupt, plugins.resolve("broken.jar"));
        Path valid = PluginJarBuilder.providerJar(tempDir, "echo.jar", "jar-echo", "1");
        Files.copy(valid, plugins.resolve("echo-plugin.jar"));

        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(plugins);

            assertThat(ids(discovered)).containsExactly("builtin-test", "jar-echo");
        }
    }

    @Test
    void jarWhoseServiceFileNamesMissingClass_isSkipped() throws Exception {
        Path plugins = pluginsDir();
        Path broken = PluginJarBuilder.jarWithMissingProvider(tempDir, "ghost.jar");
        Files.copy(broken, plugins.resolve("ghost.jar"));

        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(plugins);

            assertThat(ids(discovered)).containsExactly("builtin-test");
        }
    }

    @Test
    void nonJarFilesAreIgnored() throws Exception {
        Path plugins = pluginsDir();
        Files.writeString(plugins.resolve("readme.txt"), "not a plugin");

        try (PluginLoader loader = new PluginLoader()) {
            List<DiscoveredProvider> discovered = loader.load(plugins);

            assertThat(ids(discovered)).containsExactly("builtin-test");
        }
    }
}
