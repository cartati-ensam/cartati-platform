package com.cartati.common.logging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveDataMaskerTest {

    // ── PAN ─────────────────────────────────────────────────────────────────

    @Test
    void pan_of_13_to_19_digits_is_masked_wherever_it_is() {
        assertThat(SensitiveDataMasker.mask("card=4970101234561234;"))
                .isEqualTo("card=497010******1234;");
        assertThat(SensitiveDataMasker.mask("[4970101234561234]")).isEqualTo("[497010******1234]");
        assertThat(SensitiveDataMasker.mask("4970101234567")).isEqualTo("497010******4567");
        assertThat(SensitiveDataMasker.mask("two 4970101234561234 and 5100001234565678"))
                .isEqualTo("two 497010******1234 and 510000******5678");
    }

    @Test
    void pan_with_spaces_or_dashes_is_masked() {
        assertThat(SensitiveDataMasker.mask("card 4970 1012 3456 1234 ok"))
                .isEqualTo("card 497010******1234 ok");
        assertThat(SensitiveDataMasker.mask("card 4970-1012-3456-1234."))
                .isEqualTo("card 497010******1234.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "transactionId=3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c",
            "transactionId=12345678-1234-1234-1234-123456789012",      // a UUID made only of digits
            "id 3f2b8c1e-7a4d-4e81-1234-123456789012",                   // digit groups at the end
            "2027-01-15T10:00:00.123Z",
            "2027-01-15 10:00:00",
            "amountMinor=125000000 MAD",
            "maskedPan=497010******1234",
            "phone +212 6 12 34 56 78",
            "traceId=6f1e2a3b4c5d6e7f8091a2b3c4d5e6f7",
            "panHash=a3f5c2e1b4d6f8091a2b3c4d5e6f7081",
            "12 digits 123456789012",
            "20 digits 12345678901234567890"
    })
    void what_is_not_a_secret_is_left_unchanged(String text) {
        assertThat(SensitiveDataMasker.mask(text)).isEqualTo(text);
        assertThat(SensitiveDataMasker.containsSensitiveData(text)).isFalse();
    }

    // ── CVV / OTP / PIN, found by their name ───────────────────────────────

    @Test
    void cvv_otp_pin_values_are_hidden_in_every_usual_form() {
        assertThat(SensitiveDataMasker.mask("Req[pan=497010******1234, cvv=123, otp=482915]"))
                .isEqualTo("Req[pan=497010******1234, cvv=***, otp=***]");
        assertThat(SensitiveDataMasker.mask("{\"cvv\":\"123\",\"otp\" : \"482915\"}"))
                .isEqualTo("{\"cvv\":\"***\",\"otp\" : \"***\"}");
        assertThat(SensitiveDataMasker.mask("{\"cvv\":123}")).isEqualTo("{\"cvv\":***}");
        assertThat(SensitiveDataMasker.mask("/api/otp/verify?otp=482915&lang=fr"))
                .isEqualTo("/api/otp/verify?otp=***&lang=fr");
        assertThat(SensitiveDataMasker.mask("OTP: 482915")).isEqualTo("OTP: ***");
        assertThat(SensitiveDataMasker.mask("otpCode=482915 cvv2=123 CVC=123 pin_code=1234"))
                .isEqualTo("otpCode=*** cvv2=*** CVC=*** pin_code=***");
        assertThat(SensitiveDataMasker.mask("securityCode='123' one_time_password=482915"))
                .isEqualTo("securityCode='***' one_time_password=***");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "spinner=3",                 // contains "pin"
            "footprint=12",              // contains "otp"
            "cvvHmac=ab12cd",            // the HMAC is not the CVV
            "otp_challenges updated",    // no value
            "OTP required for 3f2b8c1e-7a4d-4e8b-9c2a-1d5e6f7a8b9c"
    })
    void words_that_only_look_like_secret_names_are_left_unchanged(String text) {
        assertThat(SensitiveDataMasker.mask(text)).isEqualTo(text);
    }

    @Test
    void null_and_empty_are_returned_as_is() {
        assertThat(SensitiveDataMasker.mask(null)).isNull();
        assertThat(SensitiveDataMasker.mask("")).isEmpty();
    }
}
