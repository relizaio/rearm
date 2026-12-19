/**
* Copyright Reliza Incorporated. 2019 - 2026. Licensed under the terms of AGPL-3.0-only.
*/
package io.reliza.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * FDAW-232 T-2: JUSTIFICATION_REQUIRED parses, every older name still parses, an unknown name reads as null, and the
 * GraphQL enum lists exactly the Java names (the summary's {@code demotions[].reason} is that enum).
 */
class ImportDemotionReasonTest {

    @Test
    void justificationRequiredParses() {
        assertEquals(ImportDemotionReason.JUSTIFICATION_REQUIRED, ImportDemotionReason.parse("JUSTIFICATION_REQUIRED"));
    }

    @Test
    void everyOlderNameStillParses() {
        for (String n : List.of("NO_FINDING_ANALYSIS_WRITE", "SAME_SCOPE_CONFLICT", "BROADER_SCOPE_CONFLICT",
                "SEVERITY_MISSING", "SEVERITY_CHANGE")) {
            assertEquals(n, ImportDemotionReason.parse(n).name());
        }
        assertNull(ImportDemotionReason.parse("NOT_A_REASON"));
    }

    @Test
    void justificationRequiredIsLast() {
        ImportDemotionReason[] all = ImportDemotionReason.values();
        assertEquals(ImportDemotionReason.JUSTIFICATION_REQUIRED, all[all.length - 1]);
    }

    @Test
    void theSchemaEnumListsExactlyTheJavaNames() throws Exception {
        String schema = Files.readString(Path.of("src/main/resources/schema/schema.graphqls"));
        Matcher m = Pattern.compile("enum ImportDemotionReason\\s*\\{([^}]*)\\}").matcher(schema);
        assertTrue(m.find(), "enum ImportDemotionReason in schema.graphqls");
        List<String> inSchema = Arrays.stream(m.group(1).trim().split("\\s+")).sorted().toList();
        List<String> inJava = Arrays.stream(ImportDemotionReason.values()).map(Enum::name).sorted().toList();
        assertEquals(inJava, inSchema);
    }
}
