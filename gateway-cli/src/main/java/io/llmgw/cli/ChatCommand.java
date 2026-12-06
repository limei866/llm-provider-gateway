package io.llmgw.cli;

import io.llmgw.core.service.GatewayService;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.GatewayException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;

/** Sends one request through the gateway and renders the unified response. */
@Command(name = "chat", mixinStandardHelpOptions = true,
        description = "Send one request to a provider.")
final class ChatCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = "--message", paramLabel = "<text>", description = "One user message.")
    private String message;

    @Option(names = "--request", paramLabel = "<file>", description = "Request JSON file.")
    private Path requestFile;

    @Option(names = "--provider", paramLabel = "<id>",
            description = "Provider id. Default: defaultProvider from the config.")
    private String providerId;

    @Option(names = "--json", description = "Print one JSON object on stdout.")
    private boolean json;

    @Option(names = "--verbose", description = "Enable DEBUG logs on stderr.")
    private boolean verbose;

    @Option(names = "--config", paramLabel = "<path>",
            description = "Config file. Default: config/gateway.yml under app.home.")
    private Path configFile;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        if ((message == null) == (requestFile == null)) {
            err.println("error: exactly one of --message or --request is required");
            spec.commandLine().usage(err);
            err.flush();
            return ExitCodes.USAGE;
        }
        if (verbose) {
            Logging.enableDebug();
        }
        try {
            ChatRequest request = message != null
                    ? RequestParser.fromMessage(message)
                    : RequestParser.fromFile(requestFile);
            try (GatewayService service = GatewayService.open(ConfigSupport.load(configFile))) {
                ChatResponse response = service.chat(request, providerId);
                Renderer.renderResponse(out, response, json);
                out.flush();
                return ExitCodes.OK;
            }
        } catch (GatewayException e) {
            Renderer.renderError(err, json, e);
            err.flush();
            return ExitCodes.forError(e.code());
        } catch (RuntimeException e) {
            Renderer.renderUnexpected(err, json, e);
            err.flush();
            return ExitCodes.CONFIG;
        }
    }
}
