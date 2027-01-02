package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainTest {
    @TempDir
    Path dir;

    private static final List<String[]> ROWS = List.of(
            new String[]{"format", "ImportOrder", "error", "formatter", ""},
            new String[]{"style", "SequencedCollectionMethodCanBeUsed", "warn", "lint", "needs types"},
            new String[]{"style", "LocalCanBeFinal", "off", "lint", ""},
            new String[]{"format", "JavaFormat", "error", "formatter", ""},
            new String[]{"style", "MyRule", "warn", "lint", "needs types, custom"}
    );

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

    @Test
    void typedFilesAreChunkedSoThatEveryThreadHasOne() throws IOException {
        Files.createDirectories(dir.resolve("src"));
        Project typed = new Project(
                dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null
        );
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 2000; i++) files.add(dir.resolve("src/F" + i + ".java"));
        assertEquals(List.of(25, 25, 25, 25), sizes(Main.chunks(ws, files.subList(1900, 2000), 20)));
        assertEquals(List.of(100), sizes(Main.chunks(ws, files.subList(1900, 2000), 1)));
        assertEquals(List.of(50, 50), sizes(Main.chunks(ws, files.subList(1900, 2000), 2)));
        assertEquals(List.of(500, 500, 500, 500), sizes(Main.chunks(ws, files, 1)));
        assertEquals(Collections.nCopies(20, 100), sizes(Main.chunks(ws, files, 20)));
    }

    private static List<Integer> sizes(List<List<Path>> chunks) {
        return chunks.stream().map(List::size).toList();
    }

    @Test
    void aProjectOrFolderIsManyFilesAndNamedFilesAreNot() {
        assertTrue(Main.formatsMany(List.of()));
        assertTrue(Main.formatsMany(List.of("--check")));
        assertTrue(Main.formatsMany(List.of("src")));
        assertFalse(Main.formatsMany(List.of("project.jsonc")));
        assertFalse(Main.formatsMany(List.of("--stdin", "A.java")));
        assertFalse(Main.formatsMany(List.of("lsp")));
        assertFalse(Main.formatsMany(List.of("--no-such-option")));
    }
}
