package io.llmgw.cli;

import picocli.CommandLine;

import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/** 进程入口。 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /**
     * 用显式传入的输出流运行 CLI。把流作为参数传入，测试就不依赖控制台编码，
     * {@code --json} 的输出也始终是 UTF-8。
     *
     * @return 进程退出码
     */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        CommandLine commandLine = new CommandLine(new RootCommand());
        commandLine.setOut(writer(out));
        commandLine.setErr(writer(err));
        commandLine.setExecutionExceptionHandler((exception, cmd, parseResult) -> {
            cmd.getErr().println("error: " + exception.getMessage());
            cmd.getErr().flush();
            return ExitCodes.CONFIG;
        });
        return commandLine.execute(args);
    }

    private static PrintWriter writer(PrintStream stream) {
        return new PrintWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8), true);
    }
}
