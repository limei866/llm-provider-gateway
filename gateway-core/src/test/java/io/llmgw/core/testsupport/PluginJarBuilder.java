package io.llmgw.core.testsupport;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Builds throw-away plugin jars for discovery tests: one that compiles a real provider, one
 * that is random bytes, and one whose service file points at a missing class.
 */
public final class PluginJarBuilder {

    private static final String FIXTURE_PACKAGE = "io.llmgw.pluginfixture";

    private static final String FIXTURE_CLASS = "PluginProvider";

    private PluginJarBuilder() {
    }

    /** Compiles a provider into {@code workDir/jarName}. */
    public static Path providerJar(Path workDir, String jarName, String providerId, String spiVersion)
            throws IOException {
        String source = """
                package io.llmgw.pluginfixture;

                import io.llmgw.spi.ChatRequest;
                import io.llmgw.spi.ChatResponse;
                import io.llmgw.spi.LlmProvider;
                import io.llmgw.spi.ProviderContext;
                import io.llmgw.spi.ProviderInfo;
                import io.llmgw.spi.Usage;

                import java.util.Map;
                import java.util.Set;

                public final class PluginProvider implements LlmProvider {

                    @Override
                    public ProviderInfo info() {
                        return new ProviderInfo("%s", "Plugin %s", "%s",
                                Set.of("text.chat"), Map.of());
                    }

                    @Override
                    public ChatResponse invoke(ChatRequest request, ProviderContext context) {
                        return new ChatResponse("from-plugin", "stop", new Usage(1, 1),
                                "self-reported", 0, null);
                    }
                }
                """.formatted(providerId, providerId, spiVersion);
        Path sourceFile = workDir.resolve("src")
                .resolve(FIXTURE_PACKAGE.replace('.', '/'))
                .resolve(FIXTURE_CLASS + ".java");
        Files.createDirectories(sourceFile.getParent());
        Files.writeString(sourceFile, source, StandardCharsets.UTF_8);

        Path classes = Files.createDirectories(workDir.resolve("classes-" + jarName));
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("a full JDK is required to build plugin fixtures");
        }
        String classpath = System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path"));
        int exitCode = compiler.run(null, null, null, "-classpath", classpath,
                "-d", classes.toString(), sourceFile.toString());
        if (exitCode != 0) {
            throw new IllegalStateException("fixture provider did not compile");
        }

        Path jar = workDir.resolve(jarName);
        Path classFile = classes.resolve(FIXTURE_PACKAGE.replace('.', '/'))
                .resolve(FIXTURE_CLASS + ".class");
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file)) {
            add(out, FIXTURE_PACKAGE.replace('.', '/') + "/" + FIXTURE_CLASS + ".class",
                    Files.readAllBytes(classFile));
            add(out, "META-INF/services/io.llmgw.spi.LlmProvider",
                    (FIXTURE_PACKAGE + "." + FIXTURE_CLASS + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return jar;
    }

    /** A file with a .jar extension that is not a jar at all. */
    public static Path corruptJar(Path workDir, String jarName) throws IOException {
        Path jar = workDir.resolve(jarName);
        Files.write(jar, new byte[]{0x50, 0x4b, 0x03, 0x04, 0x00, 0x11, 0x22});
        return jar;
    }

    /** A jar whose service file names a class that does not exist. */
    public static Path jarWithMissingProvider(Path workDir, String jarName) throws IOException {
        Path jar = workDir.resolve(jarName);
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream out = new JarOutputStream(file)) {
            add(out, "META-INF/services/io.llmgw.spi.LlmProvider",
                    "io.llmgw.pluginfixture.DoesNotExist\n".getBytes(StandardCharsets.UTF_8));
        }
        return jar;
    }

    private static void add(JarOutputStream out, String name, byte[] content) throws IOException {
        JarEntry entry = new JarEntry(name);
        out.putNextEntry(entry);
        out.write(content);
        out.closeEntry();
    }
}
