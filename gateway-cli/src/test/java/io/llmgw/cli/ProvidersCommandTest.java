package io.llmgw.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ProvidersCommandTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CONFIG = """
            defaultProvider: fake
            providers:
              mock:
                enabled: false
              fake:
                enabled: true
              upstream-error:
                enabled: true
              slow:
                enabled: false
              bad-request:
                enabled: false
              invalid:
                enabled: false
              internal:
                enabled: false
              chatty:
                enabled: false
              disabled:
                enabled: false
            """;

    @TempDir
    Path tempDir;

    private Path config;

    private String previousAppHome;

    @BeforeEach
    void setUp() throws IOException {
        config = tempDir.resolve("gateway.yml");
        Files.writeString(config, CONFIG, StandardCharsets.UTF_8);
        previousAppHome = System.getProperty("app.home");
    }

    @AfterEach
    void restoreAppHome() {
        if (previousAppHome == null) {
            System.clearProperty("app.home");
        } else {
            System.setProperty("app.home", previousAppHome);
        }
    }

    private Result run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(args,
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void tableHidesDisabledProviders() {
        Result result = run("providers", "--config=" + config);

        assertThat(result.code).isZero();
        assertThat(result.out).contains("ID").contains("fake").contains("upstream-error");
        assertThat(result.out).doesNotContain("disabled");
        assertThat(result.err).isEmpty();
    }

    @Test
    void builtInMockIsCallableThroughTheExistingCli() throws Exception {
        Files.writeString(config, "defaultProvider: mock\nproviders:\n  mock: {enabled: true}\n",
                StandardCharsets.UTF_8);
        Result result = run("chat", "--message", "hello", "--json", "--config=" + config);
        assertThat(result.code).isZero();
        JsonNode response = JSON.readTree(result.out);
        assertThat(response.get("providerId").asText()).isEqualTo("mock");
        assertThat(response.get("text").asText()).isEqualTo("[mock] 收到 1 条消息，最后一条：hello");
        assertThat(response.get("finishReason").asText()).isEqualTo("stop");
        assertThat(result.err).isEmpty();
    }

    @Test
    void jsonArrayIsParseableAndHasStableFields() throws Exception {
        Result result = run("providers", "--json", "--config=" + config);

        assertThat(result.code).isZero();
        JsonNode array = JSON.readTree(result.out);
        assertThat(array.isArray()).isTrue();
        assertThat(array).hasSize(2);
        JsonNode first = array.get(0);
        assertThat(first.get("id").asText()).isEqualTo("fake");
        assertThat(first.get("displayName").asText()).isEqualTo("Test fake");
        assertThat(first.get("spiVersion").asText()).isEqualTo("1");
        assertThat(first.get("enabled").asBoolean()).isTrue();
        assertThat(first.get("capabilities").isArray()).isTrue();
        assertThat(first.get("capabilities").get(0).asText()).isEqualTo("text.chat");
    }

    @Test
    void defaultConfigComesFromAppHome() throws IOException {
        Path configDir = Files.createDirectories(tempDir.resolve("config"));
        Files.writeString(configDir.resolve("gateway.yml"), CONFIG, StandardCharsets.UTF_8);
        System.setProperty("app.home", tempDir.toString());

        Result result = run("providers");

        assertThat(result.code).isZero();
        assertThat(result.out).contains("fake");
    }

    @Test
    void missingConfigExitsWith7() {
        Result result = run("providers", "--config=" + tempDir.resolve("nope.yml"));

        assertThat(result.code).isEqualTo(ExitCodes.CONFIG);
        assertThat(result.err).contains("CONFIG_INVALID");
    }

    @Test
    void jsonErrorGoesToStderr() {
        Result result = run("providers", "--json", "--config=" + tempDir.resolve("nope.yml"));

        assertThat(result.code).isEqualTo(ExitCodes.CONFIG);
        assertThat(result.out).isEmpty();
        assertThat(result.err).contains("CONFIG_INVALID");
    }

    private record Result(int code, String out, String err) {
    }
}
