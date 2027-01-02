package dev.jpm.format.api;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class LineDiffTest {
    @Test
    void changedLinesBecomeHunksOfWholeLines() {
        String a = "a\nb\nc\nd\ne\n", b = "a\nB\nc\nd\nx\ny\ne\n";
        assertEquals(List.of(new LineDiff.Hunk(2, 4, "B\n"), new LineDiff.Hunk(8, 8, "x\ny\n")), LineDiff.hunks(a, b));
        assertEquals(List.of(), LineDiff.hunks(a, a));
        assertEquals(List.of(new LineDiff.Hunk(0, 2, "")), LineDiff.hunks("a\nb", "b"));
    }

    @Test
    void equalLinesThatRepeatAreMatchedInOrder() {
        String a = "x\n}\n}\ny\n}\n", b = "}\n}\nz\n}\n";
        assertEquals(List.of(new LineDiff.Hunk(0, 2, ""), new LineDiff.Hunk(6, 8, "z\n")), LineDiff.hunks(a, b));
    }

    @Test
    void aFileWhoseEveryLineChangesIsDiffedQuickly() {
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        for (int k = 0; k < 1500; k++) {
            a.append("int field").append(k % 50).append(" = ").append(k).append(";\n");
            b.append("    int field").append(k % 50).append(" = ").append(k).append(";\n");
            if (k % 7 == 0) b.append("int field").append(k % 50).append(" = ").append(k).append(";\n");
        }
        List<LineDiff.Hunk> hunks = assertTimeout(
                Duration.ofSeconds(2), () -> LineDiff.hunks(a.toString(), b.toString())
        );
        StringBuilder applied = new StringBuilder(a);
        for (LineDiff.Hunk h : hunks.reversed()) applied.replace(h.start(), h.end(), h.replacement());
        assertEquals(b.toString(), applied.toString());
    }
}
