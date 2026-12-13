package com.cartati.common.logging;

import com.cartati.common.card.PanMasking;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes card secrets from a text before it is written anywhere (log line, error detail).
 * Plain Java, no dependency: {@link MaskingPatternLayout} uses it on every log line.
 *
 * <ul>
 *   <li><b>PAN</b>: any run of 13 to 19 digits (spaces or dashes allowed between digits) becomes
 *       the masked form {@code 497010******1234}. A transactionId (UUID) is never touched.</li>
 *   <li><b>CVV, OTP, PIN</b>: 3 to 6 digits look like any other number, so they are found by
 *       their NAME: {@code cvv=123}, {@code "otp":"123456"}, {@code otpCode: 123456},
 *       {@code ?otp=123456} → the value becomes {@code ***}. This covers record
 *       {@code toString()}, JSON bodies, query strings and form fields.</li>
 * </ul>
 *
 * <p>Limits: a CVV/OTP written alone ({@code "code 123456 invalide"}) cannot be recognized, and a
 * PAN glued to letters ({@code PAN4970...}) is not either (so that hex ids are left alone).
 * The rule stays: never log a PAN, CVV or OTP on purpose. This is the safety net.
 */
public final class SensitiveDataMasker {

    /** What replaces a CVV / OTP / PIN value. */
    public static final String HIDDEN = "***";

    /** key = value, key: value, "key":"value" … The key must be a whole word (not "spin", "footprint"). */
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?<![A-Za-z0-9_])"
                    + "(cvv2?|cvc2?|cvn|card_?cvv|security_?code|otp|otp_?code|one_?time_?password|pin|pin_?code)"
                    + "([\"']?\\s*[:=]\\s*[\"']?)"
                    + "([^\\s\"',;&)\\]}>]+)",
            Pattern.CASE_INSENSITIVE);

    /** Group 1: a UUID, kept as is. Group 2: 13–19 digits with optional single space/dash separators. */
    private static final Pattern UUID_OR_PAN = Pattern.compile(
            "([0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12})"
                    + "|(?<![0-9A-Za-z])(?<![0-9][ -])"
                    + "([0-9](?:[ -]?[0-9]){12,18})"
                    + "(?![0-9A-Za-z])(?![ -][0-9])");

    private SensitiveDataMasker() {
    }

    /** The same text without PAN, CVV, OTP or PIN. Null stays null. */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return maskPans(maskSecretFields(text));
    }

    /** True when {@link #mask} would change the text. */
    public static boolean containsSensitiveData(String text) {
        return text != null && !text.equals(mask(text));
    }

    private static String maskSecretFields(String text) {
        Matcher m = SECRET_FIELD.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        do {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + m.group(2) + HIDDEN));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    private static String maskPans(String text) {
        Matcher m = UUID_OR_PAN.matcher(text);
        StringBuilder out = null;
        while (m.find()) {
            if (m.group(2) == null) {
                continue;                           // a UUID: left unchanged
            }
            if (out == null) {
                out = new StringBuilder(text.length());
            }
            m.appendReplacement(out, Matcher.quoteReplacement(PanMasking.mask(m.group(2))));
        }
        if (out == null) {
            return text;
        }
        m.appendTail(out);
        return out.toString();
    }
}
