package io.llmgw.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmgw.core.config.ConfigLoader;
import io.llmgw.core.loader.PluginLoader;
import io.llmgw.core.service.GatewayService;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.Message;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

@Command(name = "gateway", mixinStandardHelpOptions = true,
        description = "Unified local LLM provider gateway. Options follow the command.")
public final class Main implements Callable<Integer> {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Parameters(index = "0", description = "providers or chat")
    private String command;
    @Option(names = "--config")
    private Path config = Path.of(System.getProperty("app.home", "."), "config", "gateway.yml");
    @Option(names = "--provider")
    private String provider;
    @Option(names = "--message")
    private String message;
    @Option(names = "--request")
    private Path requestFile;
    @Option(names = "--max-tokens")
    private Integer maxTokens;
    @Option(names = "--timeout-ms")
    private Integer timeout;
    @Option(names = "--json")
    private boolean json;

    public static void main(String[] args) {
        System.setOut(new java.io.PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8));
        System.setErr(new java.io.PrintStream(System.err, true, java.nio.charset.StandardCharsets.UTF_8));
        System.exit(new CommandLine(new Main()).execute(args));
    }

    @Override
    public Integer call() throws IOException {
        try {
            if (!"providers".equals(command) && !"chat".equals(command)) {
                throw new GatewayException(ErrorCode.INVALID_REQUEST, "command must be providers or chat", false, null);
            }
            ChatRequest request = "chat".equals(command) ? readRequest() : null;
            var settings = ConfigLoader.load(config);
            try (PluginLoader loader = new PluginLoader();
                    GatewayService gateway = new GatewayService(settings, loader.load(settings.pluginsDir()))) {
                if ("providers".equals(command)) {
                    if (json) { System.out.println(JSON.writeValueAsString(gateway.providers())); }
                    else { gateway.providers().forEach(p -> System.out.println(p.id() + "\t" + p.displayName()
                            + "\tSPI=" + p.spiVersion() + "\t" + p.capabilities())); }
                } else {
                    var response = gateway.chat(provider, request);
                    System.out.println(json ? JSON.writeValueAsString(response) : response.text());
                }
            }
            return 0;
        } catch (GatewayException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", e.code());
            error.put("message", e.getMessage());
            error.put("retriable", e.retriable());
            error.put("providerId", e.providerId());
            System.err.println(json ? JSON.writeValueAsString(error) : e.code() + ": " + e.getMessage());
            return exitCode(e.code());
        } catch (IOException e) {
            System.err.println(json ? "{\"code\":\"CONFIG_INVALID\",\"message\":\"Cannot read runtime files\",\"retriable\":false}"
                    : "CONFIG_INVALID: Cannot read runtime files");
            return 7;
        }
    }

    private ChatRequest readRequest() throws GatewayException {
        if ((message == null) == (requestFile == null)) {
            throw new GatewayException(ErrorCode.INVALID_REQUEST, "use exactly one of --message or --request", false, provider);
        }
        if (requestFile != null) {
            try {
                ChatRequest input = JSON.readValue(requestFile.toFile(), ChatRequest.class);
                if (input == null) { throw new IOException("null request"); }
                return new ChatRequest(input.messages(), maxTokens == null ? input.maxTokens() : maxTokens,
                        input.temperature(), timeout == null ? input.timeoutMs() : timeout, input.metadata());
            } catch (IOException e) {
                throw new GatewayException(ErrorCode.INVALID_REQUEST,
                        "cannot read request JSON; check messages, role and field types", false, provider);
            }
        }
        return new ChatRequest(List.of(new Message(Message.Role.USER, message)), maxTokens, null, timeout, Map.of());
    }

    public static int exitCode(ErrorCode code) {
        return switch (code) {
            case INVALID_REQUEST -> 3;
            case PROVIDER_NOT_FOUND, PROVIDER_DISABLED -> 4;
            case UPSTREAM_ERROR, INVALID_RESPONSE -> 5;
            case TIMEOUT -> 6;
            case CONFIG_INVALID, INTERNAL -> 7;
        };
    }
}
