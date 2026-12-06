package io.llmgw.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/** Root command; without a subcommand it prints usage and exits with code 2. */
@Command(name = "gw",
        version = "0.1.0",
        mixinStandardHelpOptions = true,
        description = "One CLI for several LLM providers.",
        subcommands = {ProvidersCommand.class, ChatCommand.class})
final class RootCommand implements Callable<Integer> {

    @Spec
    private CommandSpec spec;

    @Override
    public Integer call() {
        spec.commandLine().usage(spec.commandLine().getOut());
        spec.commandLine().getOut().flush();
        return ExitCodes.USAGE;
    }
}
