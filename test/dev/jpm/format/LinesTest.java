package dev.jpm.format;

import dev.jpm.format.Lines.Range;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code --lines}, {@code --changed} and {@code --since}.
 */
class LinesTest {
    @TempDir
    Path dir;

    private void git(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(
                "git",
                "-C",
                dir.toString(),
                "-c",
                "user.name=t",
                "-c",
                "user.email=t@t",
                "-c",
                "commit.gpgsign=false",
                "-c",
                "core.autocrlf=false"
        ));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), out);
    }

    private void write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    private Map<String, List<Range>> changed(String since) {
        Map<String, List<Range>> out = new HashMap<>();
        Lines.changed(dir.toAbsolutePath().normalize(), since).forEach((p, r) -> out.put(Config.rel(dir, p), r));
        return out;
    }

    @Test
    void changedLinesComeFromGit() throws IOException, InterruptedException {
        List<Range> all = List.of(new Range(1, Integer.MAX_VALUE));
        git("init", "-q", "-b", "main");
        write("a ü.txt", "1\n2\n3\n4\n");
        git("add", ".");
        assertEquals(Map.of("a ü.txt", all), changed(null), "no commit yet");
        git("commit", "-q", "-m", "one");
        assertEquals(Map.of(), changed(null));
        git("switch", "-q", "-c", "work");
        write("a ü.txt", "1\n+++ b/two\nmore\n3\n");
        write("new.txt", "x\n");
        assertEquals(
                Map.of("a ü.txt", List.of(new Range(2, 3)), "new.txt", all),
                changed(null),
                "deleted lines have none"
        );
        git("add", ".");
        git("commit", "-q", "-m", "two");
        assertEquals(Map.of(), changed(null));
        assertEquals(Map.of("a ü.txt", List.of(new Range(2, 3)), "new.txt", List.of(new Range(1, 1))), changed("main"));
        assertTrue(assertThrows(FormatException.class, () -> changed("--nothing"))
                .getMessage()
                .startsWith("git merge-base failed"));
    }

    @Test
    void onlyChangesThatTouchTheLinesAreMade() {
        String before = "class A {\n  int a;\n    int b;\n  int c;\n}\n",
                after = "class A {\n    int a;\n    int b;\n    int c;\n}\n";
        assertEquals(before.replace("  int c", "    int c"), Lines.apply(before, after, List.of(new Range(4, 4))));
        assertEquals(after, Lines.apply(before, after, List.of(new Range(1, 9))));
        assertEquals(before, Lines.apply(before, after, List.of(new Range(3, 3), new Range(5, 9))));
    }

    @Test
    void aBraceThatMovesPastALineIsMovedAsAWhole() {
        String before = "a {\n  x }\n}\nb\n", after = "a {\n  x\n}\n}\nb\n";
        for (int line = 1; line < 5; line++) {
            String out = Lines.apply(before, after, List.of(new Range(line, line)));
            assertTrue(out.equals(before) || out.equals(after), out);
        }
        assertEquals(after, Lines.apply(before, after, List.of(new Range(2, 2))));
    }

    @Test
    void theOptionsAreChecked() {
        assertEquals(
                List.of(new Range(3, 8), new Range(5, 5)),
                Main.parse(List.of("A.java", "--lines", "3:8", "--lines=5")).lines()
        );
        assertEquals("main", Main.parse(List.of("--since=main")).since());
        assertTrue(Main.parse(List.of("--since", "main")).changed());
        for (List<String> bad : List.of(
                List.of("--lines", "3:8"),
                List.of("A.java", "--lines", "8:3"),
                List.of("A.java", "--lines", "x"),
                List.of("A.java", "--lines", "1", "--changed"),
                List.of("--stdin", "A.java", "--changed")
        )) {
            assertThrows(FormatException.class, () -> Main.parse(bad), bad.toString());
        }
    }
}
