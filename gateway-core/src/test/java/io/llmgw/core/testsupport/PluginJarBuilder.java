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
 * 为发现流程测试构造一次性插件 jar：一个编译真实 Provider，一个是随机字节，
 * 还有一个的 service 文件指向不存在的类。
 */
public final class PluginJarBuilder {

    private static final String FIXTURE_PACKAGE = "io.llmgw.pluginfixture";

    private static final String FIXTURE_CLASS = "PluginProvider";

    private PluginJarBuilder() {
    }

    /** 把一个 Provider 编译进 {@code workDir/jarName}。 */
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

    /** 扩展名为 .jar、但根本不是 jar 的文件。 */
    public static Path corruptJar(Path workDir, String jarName) throws IOException {
        Path jar = workDir.resolve(jarName);
        Files.write(jar, new byte[]{0x50, 0x4b, 0x03, 0x04, 0x00, 0x11, 0x22});
        return jar;
    }

    /** service 文件里写着一个不存在的类的 jar。 */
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
