package io.llmgw.cli;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ChatCommandTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CONFIG = """
            defaultProvider: fake
            requestTimeoutMs: 400
            providers:
              mock:
                enabled: false
              fake:
                enabled: true
              slow:
                enabled: true
              upstream-error:
                enabled: true
              bad-request:
                enabled: true
              invalid:
                enabled: true
              internal:
                enabled: true
              chatty:
                enabled: true
              disabled:
                enabled: false
            """;

    @TempDir
    Path tempDir;

    private Path config;

    @BeforeEach
    void writeConfig() throws IOException {
        config = tempDir.resolve("gateway.yml");
        Files.writeString(config, CONFIG, StandardCharsets.UTF_8);
    }

    @AfterEach
    void resetLogging() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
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

    private Result chat(String... extra) {
        String[] args = new String[extra.length + 2];
        args[0] = "chat";
        System.arraycopy(extra, 0, args, 1, extra.length);
        args[extra.length + 1] = "--config=" + config;
        return run(args);
    }

    @Test
    void jsonSuccessIsOneLineAndParseable() throws Exception {
        Result result = chat("--message", "hello", "--json");

        assertThat(result.code).isZero();
        assertThat(result.out.strip().lines().count()).isEqualTo(1);
        JsonNode response = JSON.readTree(result.out);
        assertThat(response.get("text").asText()).isEqualTo("echo:hello");
        assertThat(response.get("finishReason").asText()).isEqualTo("stop");
        assertThat(response.get("providerId").asText()).isEqualTo("fake");
        assertThat(response.get("usage").get("promptTokens").asInt()).isEqualTo(2);
        assertThat(response.get("usage").get("completionTokens").asInt()).isEqualTo(3);
        assertThat(response.get("requestId").asText())
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(response.get("latencyMs").isNumber()).isTrue();
        assertThat(result.err).isEmpty();
    }

    @Test
    void humanOutputKeepsUnifiedFields() {
        Result result = chat("--message", "hello");

        assertThat(result.code).isZero();
        assertThat(result.out).contains("text: echo:hello")
                .contains("provider: fake")
                .contains("finishReason: stop")
                .contains("usage: prompt=2 completion=3");
        assertThat(result.err).isEmpty();
    }

    @Test
    void requestFileIsEquivalentToMessage() throws Exception {
        Path request = tempDir.resolve("request.json");
        Files.writeString(request, """
                {
                  "messages": [
                    {"role": "system", "content": "be brief"},
                    {"role": "user", "content": "from file"}
                  ],
                  "maxTokens": 32,
                  "temperature": 0.2
                }
                """, StandardCharsets.UTF_8);

        Result result = chat("--request", request.toString());

        assertThat(result.code).isZero();
        assertThat(result.out).contains("text: echo:from file");
    }

    @Test
    void unknownProviderExitsWith4() {
        Result result = chat("--message", "hello", "--provider", "ghost");

        assertThat(result.code).isEqualTo(ExitCodes.PROVIDER);
        assertThat(result.err).contains("PROVIDER_NOT_FOUND").contains("ghost");
        assertThat(result.out).isEmpty();
    }

    @Test
    void disabledProviderExitsWith4() {
        Result result = chat("--message", "hello", "--provider", "disabled");

        assertThat(result.code).isEqualTo(ExitCodes.PROVIDER);
        assertThat(result.err).contains("PROVIDER_DISABLED");
    }

    @Test
    void slowProviderExitsWith6() {
        long start = System.nanoTime();
        Result result = chat("--message", "hello", "--provider", "slow");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(result.code).isEqualTo(ExitCodes.TIMEOUT);
        assertThat(result.err).contains("TIMEOUT");
        assertThat(elapsedMs).isLessThan(3000);
    }

    @Test
    void upstreamErrorExitsWith5() {
        Result result = chat("--message", "hello", "--provider", "upstream-error");

        assertThat(result.code).isEqualTo(ExitCodes.UPSTREAM);
        assertThat(result.err).contains("UPSTREAM_ERROR").contains("[retriable]");
    }

    @Test
    void nonRetriableUpstreamErrorExitsWith5() {
        Result result = chat("--message", "hello", "--provider", "bad-request");

        assertThat(result.code).isEqualTo(ExitCodes.UPSTREAM);
        assertThat(result.err).contains("UPSTREAM_ERROR").doesNotContain("[retriable]");
    }

    @Test
    void invalidResponseExitsWith5() {
        Result result = chat("--message", "hello", "--provider", "invalid");

        assertThat(result.code).isEqualTo(ExitCodes.UPSTREAM);
        assertThat(result.err).contains("INVALID_RESPONSE");
    }

    @Test
    void runtimeFailureExitsWith7() {
        Result result = chat("--message", "hello", "--provider", "internal");

        assertThat(result.code).isEqualTo(ExitCodes.CONFIG);
        assertThat(result.err).contains("INTERNAL");
        assertThat(result.out).isEmpty();
    }

    @Test
    void emptyMessageExitsWith3() {
        Result result = chat("--message", "");

        assertThat(result.code).isEqualTo(ExitCodes.INVALID_REQUEST);
        assertThat(result.err).contains("INVALID_REQUEST");
    }

    @Test
    void malformedRequestFileExitsWith3() throws Exception {
        Path request = tempDir.resolve("bad.json");
        Files.writeString(request, "{\"messages\": []}", StandardCharsets.UTF_8);

        Result result = chat("--request", request.toString());

        assertThat(result.code).isEqualTo(ExitCodes.INVALID_REQUEST);
        assertThat(result.err).contains("messages");
    }

    @Test
    void unknownRoleInRequestFileExitsWith3() throws Exception {
        Path request = tempDir.resolve("role.json");
        Files.writeString(request,
                "{\"messages\": [{\"role\": \"wizard\", \"content\": \"hi\"}]}", StandardCharsets.UTF_8);

        Result result = chat("--request", request.toString());

        assertThat(result.code).isEqualTo(ExitCodes.INVALID_REQUEST);
        assertThat(result.err).contains("role");
    }

    @Test
    void missingInputExitsWith2() {
        Result result = chat();

        assertThat(result.code).isEqualTo(ExitCodes.USAGE);
        assertThat(result.err).contains("exactly one of --message or --request");
    }

    @Test
    void missingConfigExitsWith7() {
        Result result = run("chat", "--message", "hi", "--config=" + tempDir.resolve("nope.yml"));

        assertThat(result.code).isEqualTo(ExitCodes.CONFIG);
        assertThat(result.err).contains("CONFIG_INVALID");
    }

    @Test
    void verboseStillPrintsSingleJsonLine() {
        Result result = chat("--message", "hello", "--json", "--verbose");

        assertThat(result.code).isZero();
        assertThat(result.out.strip().lines().count()).isEqualTo(1);
        assertThat(LoggerFactory.getILoggerFactory()).isInstanceOf(LoggerContext.class);
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        assertThat(context.getLogger(Logger.ROOT_LOGGER_NAME).getLevel()).isEqualTo(Level.DEBUG);
    }

    @Test
    void noSubcommandPrintsUsageAndExitsWith2() {
        Result result = run();

        assertThat(result.code).isEqualTo(ExitCodes.USAGE);
        assertThat(result.out).contains("providers").contains("chat");
    }

    private record Result(int code, String out, String err) {
    }
}
