package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * {@code .editorconfig}: its indents and line widths where jpm-format's own config sets none.
 */
class EditorConfigTest {
    @TempDir
    Path dir;

    private Workspace open() {
        return Workspace.open(dir, Project.untyped(dir, "test"), false, w -> {
        });
    }

    private void write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    private Map<String, Object> of(String pattern, String file) {
        EditorConfig c = EditorConfig.parse(dir, "[" + pattern + "]\nindent_size = 3\n");
        return EditorConfig.settings(List.of(c), dir.resolve(file));
    }

    @Test
    void patternsMatchAsTheSpecificationSays() {
        for (String[] hit : new String[][]{
            {"*", "a/b.java"}, {"*.java", "a/b/C.java"}, {"*.{java,kt}", "C.kt"}, {"src/**.java", "src/a/B.java"},
            {"/src/*.java", "src/B.java"}, {"src/**/x.sh", "src/x.sh"}, {"[ab].sh", "x/a.sh"}, {"[!ab].sh", "c.sh"},
            {"v{1..3}.sh", "v2.sh"}, {"{a,b{c,d}}.sh", "bd.sh"}, {"{Makefile,**.mk}", "Makefile"}, {"a?.sh", "ab.sh"},
        }) {
            assertEquals(Map.of("indentWidth", 3L), of(hit[0], hit[1]), hit[0] + " matches " + hit[1]);
        }
        for (String[] miss : new String[][]{
            {"*.java", "a.kt"}, {"src/*.java", "src/a/B.java"}, {"[!ab].sh", "a.sh"}, {"v{1..3}.sh", "v4.sh"},
            {"a.sh", "aXsh"}, {"{a}.sh", "a.sh"}, {"[", "a"},
        }) {
            assertEquals(Map.of(), of(miss[0], miss[1]), miss[0] + " does not match " + miss[1]);
        }
    }

    @Test
    void theInnermostFileAndTheLastSectionWinAndRootStopsTheSearch() throws IOException {
        write(
                ".editorconfig",
                "[*]\nindent_size = 2\nindent_style = tab\nmax_line_length = 90\n[*.java]\nINDENT_SIZE = 3 \n"
        );
        write("a/.editorconfig", "# inner\n[*.java]\nmax_line_length = off\nindent_size = tab\ntab_width = 8\n");
        write("b/.editorconfig", "root = true\n; nothing\n[*]\nij_continuation_indent_size = 6\nindent_size = many\n");
        Config c = open().config;
        assertEquals(List.of(3, 90, true), of(c.settings("A.java")));
        assertEquals(List.of(8, 120, true), of(c.settings("a/A.java")));
        assertEquals(List.of(4, 120, false), of(c.settings("b/A.java")));
        assertEquals(6, c.settings("b/A.java").continuationIndentWidth());
        assertEquals(8, c.settings("a/A.java").arrayIndentWidth(), "an array's elements are indented by indentWidth");
        assertEquals(Map.of("indent", 2L, "useTabs", true), c.formatOptions("a.sh", "shell"));
        assertEquals(Map.of("indent", 2L, "lineWidth", 90L), c.formatOptions("a.yml", "yaml"), "YAML has no tabs");
    }

    private static List<Object> of(Config.Settings s) {
        return List.of(s.indentWidth(), s.lineWidth(), s.useTabs());
    }

    @Test
    void jpmFormatsOwnConfigWinsAndChangesInvalidateTheCache() throws IOException {
        write(".editorconfig", "[*]\nindent_size = 2\nmax_line_length = 90\n");
        write("jpm-format.jsonc", "{ \"default\": { \"lineWidth\": 100 }, \"shell\": { \"indentWidth\": 8 } }");
        Config c = open().config;
        assertEquals(List.of(2, 100, false), of(c.settings("A.java")));
        assertEquals(Map.of("indent", 8L), c.formatOptions("a.sh", "shell"));
        write(".editorconfig", "[*]\nindent_size = 4\nmax_line_length = 90\n");
        assertNotEquals(c.hash, open().config.hash);
    }
}
