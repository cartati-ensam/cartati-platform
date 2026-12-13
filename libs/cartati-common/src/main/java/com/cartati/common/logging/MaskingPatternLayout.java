package com.cartati.common.logging;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * A Logback {@link PatternLayout} that passes the WHOLE formatted line (message, arguments,
 * exception and stack trace, MDC values) through {@link SensitiveDataMasker} before it is written.
 *
 * <p>Use it through {@link MaskingPatternLayoutEncoder}, or simply include
 * {@code com/cartati/common/logging/console-appender.xml} (see the README).
 */
public class MaskingPatternLayout extends PatternLayout {

    @Override
    public String doLayout(ILoggingEvent event) {
        return SensitiveDataMasker.mask(super.doLayout(event));
    }
}
