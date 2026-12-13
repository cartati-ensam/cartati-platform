package com.cartati.common.status;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The Java enums must have EXACTLY the values of contracts/common/common.yaml.
 * If someone changes the contract without changing this library (or the opposite),
 * this test fails. Runs from libs/cartati-common, so the contract is ../../contracts.
 */
class ContractAlignmentTest {

    private static final Path COMMON_YAML = Path.of("../../contracts/common/common.yaml");

    @Test
    void transaction_status_matches_the_contract() throws IOException {
        assertEquals(enumInContract("TransactionStatus"), names(TransactionStatus.values()));
    }

    @Test
    void refusal_code_matches_the_contract() throws IOException {
        assertEquals(enumInContract("RefusalCode"), names(RefusalCode.values()));
    }

    @Test
    void every_refusal_code_has_a_label() {
        for (RefusalCode code : RefusalCode.values()) {
            assertFalse(code.label().isBlank(), code + " has no label");
        }
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    /** Reads "enum: [A, B]" or the "enum:\n  - A\n  - B" list under the given schema. */
    private static List<String> enumInContract(String schema) throws IOException {
        List<String> lines = Files.readAllLines(COMMON_YAML);
        int i = 0;
        while (!lines.get(i).trim().equals(schema + ":")) {
            i++;
        }
        while (!lines.get(i).trim().startsWith("enum:")) {
            i++;
        }
        String enumLine = lines.get(i).trim();
        Matcher inline = Pattern.compile("enum:\\s*\\[(.*)]").matcher(enumLine);
        if (inline.find()) {
            return Arrays.stream(inline.group(1).split(",")).map(String::trim).toList();
        }
        List<String> values = new ArrayList<>();
        Pattern item = Pattern.compile("^-\\s*([A-Z_]+)");
        for (i++; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.startsWith("#")) {
                continue;               // comment inside the list (e.g. a TODO)
            }
            Matcher m = item.matcher(line);
            if (!m.find()) {
                break;                  // end of the list
            }
            values.add(m.group(1));
        }
        return values;
    }
}
