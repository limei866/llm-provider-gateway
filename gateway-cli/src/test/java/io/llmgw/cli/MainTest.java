package io.llmgw.cli;

import io.llmgw.spi.ErrorCode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MainTest {
    @TempDir Path directory;
    @Test void cliFlow() throws Exception {
        Path config = directory.resolve("config.yml");
        Files.writeString(config, "defaultProvider: mock\nproviders:\n  mock: {}\n");
        assertEquals(0, new CommandLine(new Main()).execute("chat", "--config", config.toString(), "--message", "hello", "--json"));
        assertEquals(3, new CommandLine(new Main()).execute("chat", "--config", config.toString(), "--message", ""));
        assertEquals(4, new CommandLine(new Main()).execute("chat", "--config", config.toString(), "--message", "hello", "--provider", "missing"));
        assertEquals(7, new CommandLine(new Main()).execute("providers", "--config", directory.resolve("missing").toString()));
        assertEquals(6, Main.exitCode(ErrorCode.TIMEOUT));
        assertEquals(5, Main.exitCode(ErrorCode.INVALID_RESPONSE));
    }
}
