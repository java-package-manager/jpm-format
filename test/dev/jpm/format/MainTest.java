package dev.jpm.format;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainTest {
    private static final List<String[]> ROWS = List.of(
            new String[]{"format", "ImportOrder", "error", "formatter", ""},
            new String[]{"style", "SequencedCollectionMethodCanBeUsed", "warn", "lint", "needs types"},
            new String[]{"style", "LocalCanBeFinal", "off", "lint", ""},
            new String[]{"format", "JavaFormat", "error", "formatter", ""},
            new String[]{"style", "MyRule", "warn", "lint", "needs types, custom"});

    @Test
    void rulesLineUpInColumns() {
        assertEquals("""
                format
                  ImportOrder                         error  formatter
                  JavaFormat                          error  formatter
                style
                  SequencedCollectionMethodCanBeUsed  warn   lint       (needs types)
                  LocalCanBeFinal                     off    lint
                  MyRule                              warn   lint       (needs types, custom)
                """, Main.rulesTable(ROWS, false));
    }

    @Test
    void colorBoldsCategoriesColorsLevelsAndDimsRulesThatAreOff() {
        String out = Main.rulesTable(ROWS, true);
        assertTrue(out.startsWith("\u001b[1mformat\u001b[0m\n"), out);
        assertTrue(out.contains("\u001b[31merror\u001b[0m"), out);
        assertTrue(out.contains("\u001b[33mwarn \u001b[0m"), out);
        assertTrue(out.contains("\u001b[2m  LocalCanBeFinal                     off    lint\u001b[0m"), out);
    }
}
