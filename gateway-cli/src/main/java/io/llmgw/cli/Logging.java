package io.llmgw.cli;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import org.slf4j.LoggerFactory;

/** Bridges the {@code --verbose} flag to the logging backend. */
final class Logging {

    private Logging() {
    }

    /** Switches the root logger to DEBUG; the appender writes to stderr only. */
    static void enableDebug() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.DEBUG);
        }
    }
}
