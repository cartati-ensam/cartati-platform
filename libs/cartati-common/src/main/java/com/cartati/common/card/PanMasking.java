package com.cartati.common.card;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Masks a card number (PAN): first 6 digits (BIN) + stars + last 4 digits.
 *
 * <p>Rule (cahier §5, contracts/common/common.yaml MaskedPan): the full PAN exists only
 * at the issuer (card-service, token-service, issuer-auth-service while it forwards it).
 * Every other service, screen, response, database and log line uses the masked form:
 *
 * <pre>
 *   PanMasking.mask("4970101234561234")      → "497010******1234"
 *   PanMasking.mask("4970 1012 3456 1234")   → "497010******1234"  (spaces / dashes ignored)
 *   PanMasking.mask("4970101234567891234")   → "497010*********1234"
 * </pre>
 *
 * At least 6 stars are written, so the result always matches the contract's MaskedPan
 * pattern, even for a 13 to 15 digit PAN (the length is then hidden too).
 */
public final class PanMasking {

    /** Same pattern as {@code MaskedPan} in contracts/common/common.yaml. */
    public static final Pattern MASKED_PAN = Pattern.compile("^[0-9]{6}\\*{6,9}[0-9]{4}$");

    public static final int MIN_LENGTH = 13;
    public static final int MAX_LENGTH = 19;

    private static final int BIN_LENGTH = 6;
    private static final int LAST_DIGITS = 4;
    private static final int MIN_STARS = 6;

    private PanMasking() {
    }

    /**
     * @param pan 13 to 19 digits, spaces and dashes allowed between them
     * @return the masked PAN, e.g. {@code 497010******1234}
     * @throws IllegalArgumentException if it is not a PAN. The message never contains the input.
     */
    public static String mask(String pan) {
        Objects.requireNonNull(pan, "pan");
        String digits = digitsOnly(pan);
        if (digits == null) {
            throw new IllegalArgumentException(
                    "Not a PAN: expected " + MIN_LENGTH + " to " + MAX_LENGTH + " digits");
        }
        return maskDigits(digits);
    }

    /** True when the text is already a masked PAN ({@code 497010******1234}). */
    public static boolean isMasked(String text) {
        return text != null && MASKED_PAN.matcher(text).matches();
    }

    private static String maskDigits(String digits) {
        int stars = Math.max(MIN_STARS, digits.length() - BIN_LENGTH - LAST_DIGITS);
        return digits.substring(0, BIN_LENGTH)
                + "*".repeat(stars)
                + digits.substring(digits.length() - LAST_DIGITS);
    }

    /** The digits of a PAN without spaces / dashes, or null if it is not 13–19 digits. */
    private static String digitsOnly(String pan) {
        StringBuilder digits = new StringBuilder(MAX_LENGTH);
        for (int i = 0; i < pan.length(); i++) {
            char c = pan.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            } else if (c != ' ' && c != '-') {
                return null;
            }
            if (digits.length() > MAX_LENGTH) {
                return null;
            }
        }
        return digits.length() >= MIN_LENGTH ? digits.toString() : null;
    }
}
