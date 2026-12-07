package io.llmgw.cli;

import io.llmgw.core.config.ConfigLoader;
import io.llmgw.core.config.GatewayConfig;
import io.llmgw.spi.GatewayException;

import java.nio.file.Path;

/** 解析配置文件并加载，使两个子命令的行为保持一致。 */
final class ConfigSupport {

    private ConfigSupport() {
    }

    /** 默认配置位置：{@code app.home} 下的 {@code config/gateway.yml}。 */
    static Path defaultConfigPath() {
        String home = System.getProperty("app.home");
        Path base = home == null || home.isBlank() ? Path.of("") : Path.of(home);
        return base.resolve("config").resolve("gateway.yml");
    }

    static GatewayConfig load(Path configFile) throws GatewayException {
        return ConfigLoader.load(configFile == null ? defaultConfigPath() : configFile);
    }
}
