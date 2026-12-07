package io.llmgw.cli;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import org.slf4j.LoggerFactory;

/** 把 {@code --verbose} 开关接入日志后端。 */
final class Logging {

    private Logging() {
    }

    /** 把根 logger 切到 DEBUG 级别；appender 只往 stderr 输出。 */
    static void enableDebug() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.DEBUG);
        }
    }
}
