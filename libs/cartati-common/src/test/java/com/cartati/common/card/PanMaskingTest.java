package com.cartati.common.card;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PanMaskingTest {

    @Test
    void keeps_the_bin_and_the_last_four_digits() {
        assertThat(PanMasking.mask("4970101234561234")).isEqualTo("497010******1234");
        assertThat(PanMasking.mask("4970101234567891234")).isEqualTo("497010*********1234");
    }

    @Test
    void spaces_and_dashes_are_ignored() {
        assertThat(PanMasking.mask("4970 1012 3456 1234")).isEqualTo("497010******1234");
        assertThat(PanMasking.mask("4970-1012-3456-1234")).isEqualTo("497010******1234");
    }

    @Test
    void short_pan_still_gets_six_stars_so_it_matches_the_contract() {
        String masked = PanMasking.mask("4970101234567");          // 13 digits
        assertThat(masked).isEqualTo("497010******4567");
        assertThat(PanMasking.isMasked(masked)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4970101234561234", "4970101234567", "497010123456789", "4970101234567891234"})
    void every_masked_pan_matches_the_contract_pattern(String pan) {
        assertThat(PanMasking.mask(pan)).matches(PanMasking.MASKED_PAN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123456789012", "49701012345678912345", "4970A01234561234", "497010******1234"})
    void refuses_what_is_not_a_pan_without_echoing_it(String notAPan) {
        assertThatThrownBy(() -> PanMasking.mask(notAPan))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> {
                    if (!notAPan.isEmpty()) {
                        assertThat(e.getMessage()).doesNotContain(notAPan);
                    }
                });
    }

    @Test
    void recognizes_a_masked_pan() {
        assertThat(PanMasking.isMasked("497010******1234")).isTrue();
        assertThat(PanMasking.isMasked("4970101234561234")).isFalse();
        assertThat(PanMasking.isMasked("4970********1234")).isFalse();
        assertThat(PanMasking.isMasked(null)).isFalse();
    }
}
