package io.llmgw.cli;

import io.llmgw.core.service.GatewayService;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.ProviderInfo;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;

/** Lists the providers the gateway can call. */
@Command(name = "providers", mixinStandardHelpOptions = true,
        description = "List discovered providers.")
final class ProvidersCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Option(names = "--json", description = "Print a single JSON array.")
    private boolean json;

    @Option(names = "--config", paramLabel = "<path>",
            description = "Config file. Default: config/gateway.yml under app.home.")
    private Path configFile;

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        PrintWriter err = spec.commandLine().getErr();
        try (GatewayService service = GatewayService.open(ConfigSupport.load(configFile))) {
            List<ProviderInfo> providers = service.providers();
            Renderer.renderProviders(out, providers, json);
            out.flush();
            return ExitCodes.OK;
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
