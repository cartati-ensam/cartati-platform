package com.cartati.common.logging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.joran.spi.JoranException;
import org.slf4j.MDC;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * A real Logback context configured EXACTLY like a service: a logback-spring.xml that includes
 * the shipped com/cartati/common/logging/console-appender.xml. Captures what reaches the console.
 */
final class LogCapture {

    private static final String SERVICE_LOGBACK_XML = """
            <configuration>
                <include resource="com/cartati/common/logging/console-appender.xml"/>
                <root level="DEBUG">
                    <appender-ref ref="CONSOLE"/>
                </root>
            </configuration>
            """;

    private final LoggerContext context = new LoggerContext();

    LogCapture() {
        context.setMDCAdapter(MDC.getMDCAdapter());   // the MDC that TransactionMdc writes to
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        try {
            configurator.doConfigure(new ByteArrayInputStream(
                    SERVICE_LOGBACK_XML.getBytes(StandardCharsets.UTF_8)));
        } catch (JoranException e) {
            throw new IllegalStateException(e);
        }
        if (context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("CONSOLE") == null) {
            throw new IllegalStateException("console-appender.xml did not define CONSOLE: "
                    + context.getStatusManager().getCopyOfStatusList());
        }
    }

    Logger logger(String name) {
        return context.getLogger(name);
    }

    /** Runs the code and returns everything written to the console meanwhile. */
    synchronized String capture(Runnable logging) {
        PrintStream original = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            logging.run();
        } finally {
            System.setOut(original);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    void stop() {
        context.stop();
    }
}
