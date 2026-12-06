package io.llmgw.cli;

import io.llmgw.core.config.ConfigLoader;
import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.GatewayException;

import java.nio.file.Path;

/** Resolves the config file and loads it, so both subcommands behave the same way. */
final class ConfigSupport {

    private ConfigSupport() {
    }

    /** Default config location: {@code config/gateway.yml} below {@code app.home}. */
    static Path defaultConfigPath() {
        String home = System.getProperty("app.home");
        Path base = home == null || home.isBlank() ? Path.of("") : Path.of(home);
        return base.resolve("config").resolve("gateway.yml");
    }

    static GatewayConfig load(Path configFile) throws GatewayException {
        return ConfigLoader.load(configFile == null ? defaultConfigPath() : configFile);
    }
}
