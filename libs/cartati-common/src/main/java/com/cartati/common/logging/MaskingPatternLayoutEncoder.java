package com.cartati.common.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.pattern.PatternLayoutEncoderBase;

/**
 * Drop-in replacement for Logback's {@code PatternLayoutEncoder}: same {@code <pattern>} and
 * {@code <charset>}, but every line goes through {@link SensitiveDataMasker} (no PAN, CVV, OTP).
 *
 * <pre>{@code
 * <encoder class="com.cartati.common.logging.MaskingPatternLayoutEncoder">
 *     <pattern>%d %5p [tx=%X{transactionId:-}] %logger : %m%n</pattern>
 * </encoder>
 * }</pre>
 */
public class MaskingPatternLayoutEncoder extends PatternLayoutEncoderBase<ILoggingEvent> {

    @Override
    public void start() {
        MaskingPatternLayout maskingLayout = new MaskingPatternLayout();
        maskingLayout.setContext(context);
        maskingLayout.setPattern(getPattern());
        maskingLayout.setOutputPatternAsHeader(outputPatternAsHeader);
        maskingLayout.start();
        this.layout = maskingLayout;
        super.start();
    }
}
