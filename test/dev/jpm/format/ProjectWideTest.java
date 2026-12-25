package dev.jpm.format;

import dev.jpm.format.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * IntelliJ's inspections that need every call in the project: {@code SameParameterValue}, {@code UnusedReturnValue} and
 * {@code EmptyMethod}, which are on by default.
 */
class ProjectWideTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private void write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    /**
     * The findings of {@code rule} in {@code src/a/A.java}: once without an index, and the same with one read from disk.
     */
    private List<String> found(String rule) {
        Project p = new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Engine engine = Workspace.open(dir, p, false, warnings::add).engine;
        List<String> report = List.of("src/a/A.java");
        List<Finding> plain = engine.projectFindings(report, Engine.Mode.CHECK).getOrDefault("src/a/A.java", List.of());
        ProjectIndex index = ProjectIndex.open(dir);
        engine.projectFindings(report, Engine.Mode.CHECK, index, Map.of());
        index.save();
        assertEquals(
                plain,
                engine.projectFindings(report, Engine.Mode.CHECK, ProjectIndex.open(dir), Map.of())
                        .getOrDefault("src/a/A.java", List.of())
        );
        assertEquals(List.of(), warnings);
        return plain.stream().filter(f -> f.rule().equals(rule)).map(Finding::brief).toList();
    }

    @Test
    void parametersWithTheSameValueInEveryCall() throws IOException {
        write("src/a/A.java", """
                package a;

                class A {
                    static final int MAX = 3;
                    static int next = 1;

                    private int one(int same, int other) { return same + other; }

                    int two(String s, Thread.State t, int max, int field) { return s.length() + max + field; }

                    int once(int n) { return n; }

                    public int open(int n) { return n; }

                    int named(int n) { return n; }

                    int rest(int n, String... more) { return n; }

                    @SuppressWarnings("SameParameterValue")
                    int quiet(int n) { return n; }

                    int use() {
                        java.util.function.IntUnaryOperator f = this::named;
                        return one(-1, 2) + one((-1), 3) + two("a", Thread.State.NEW, MAX, next) + once(1) + open(1) + open(1)
                                + named(1) + named(1) + rest(1, "a") + rest(1, "a") + f.applyAsInt(1) + quiet(1) + quiet(1);
                    }
                }
                """);
        write("src/a/B.java", """
                package a;

                class B {
                    int use(A a) { return a.two("a", Thread.State.NEW, a.MAX, A.next); }
                }
                """);
        assertEquals(
                List.of(
                        "7:25 complexity/SameParameterValue Value of parameter 'same' is always '-1'",
                        "9:20 complexity/SameParameterValue Value of parameter 's' is always '\"a\"'",
                        "9:36 complexity/SameParameterValue Value of parameter 't' is always 'State.NEW'",
                        "9:43 complexity/SameParameterValue Value of parameter 'max' is always 'A.MAX'",
                        "17:18 complexity/SameParameterValue Value of parameter 'n' is always '1'"
                ),
                found("SameParameterValue")
        );
        write("src/a/C.java", "package a;\n\nclass C {\n    int use(A a) { return a.two(\"b\", null, 3, 1); }\n}\n");
        assertEquals(
                List.of(
                        "7:25 complexity/SameParameterValue Value of parameter 'same' is always '-1'",
                        "17:18 complexity/SameParameterValue Value of parameter 'n' is always '1'"
                ),
                found("SameParameterValue")
        );
    }

    @Test
    void resultsNoCallUses() throws IOException {
        write("src/a/A.java", """
                package a;

                class A implements java.util.function.IntSupplier {
                    int ignored() { return 1; }

                    int used() { return 1; }

                    int uncalled() { return 1; }

                    A chained() { return this; }

                    <T> T generic(T t) { return t; }

                    @Override
                    public int getAsInt() { return 1; }

                    int below() { return 1; }

                    int referenced() { return 1; }

                    void use(java.util.List<A> all) {
                        ignored();
                        for (int i = 0; i < 3; ignored()) i++;
                        used();
                        chained();
                        generic("");
                        getAsInt();
                        below();
                        referenced();
                        all.forEach(A::referenced);
                    }
                }
                """);
        write("src/a/B.java", """
                package a;

                class B extends A {
                    int n = used();

                    @Override
                    int below() { return n; }
                }
                """);
        assertEquals(
                List.of("4:9 complexity/UnusedReturnValue Return value of 'ignored()' is never used"),
                found("UnusedReturnValue")
        );
    }

    @Test
    void methodsThatDoNothing() throws IOException {
        write("src/a/A.java", """
                package a;

                class A extends B implements Runnable {
                    void empty() {}

                    void why() {
                        /* nothing to do */
                    }

                    @Override
                    public void run() {}

                    void hook() {}

                    @Override
                    void nothing() {}

                    @Override
                    void something() {}

                    @Override
                    int same(int a, int b) { return super.same(a, b); }

                    @Override
                    int swapped(int a, int b) { return super.swapped(b, a); }

                    @Override
                    public int wider() { return super.wider(); }

                    @Override
                    public String toString() { return super.toString(); }

                    void noop() {}

                    void use() {
                        empty();
                        Runnable r = this::noop;
                        r.run();
                    }
                }

                class Sub extends A {
                    @Override
                    void hook() { System.out.println(); }
                }
                """);
        write("src/a/B.java", """
                package a;

                class B {
                    void nothing() {}

                    void something() { System.out.println(); }

                    int same(int a, int b) { return a; }

                    int swapped(int a, int b) { return a; }

                    int wider() { return 1; }
                }
                """);
        assertEquals(
                List.of(
                        "4:10 complexity/EmptyMethod Method 'empty()' is empty",
                        "16:10 complexity/EmptyMethod Empty method 'nothing()' overrides an empty method",
                        "22:9 complexity/EmptyMethod Method 'same()' only calls the method it overrides",
                        "31:19 complexity/EmptyMethod Method 'toString()' only calls the method it overrides"
                ),
                found("EmptyMethod")
        );
    }

    @Test
    void whatAModuleExportsIsLeftAlone() throws IOException {
        write("src/module-info.java", "module m {\n    exports a;\n}\n");
        write("src/a/A.java", """
                package a;

                public class A {
                    protected void hook() {}

                    protected int f(int n) { return n; }

                    int g(int n) { return n; }

                    void use() {
                        f(1);
                        f(1);
                        g(1);
                    }
                }
                """);
        assertEquals(List.of(), found("EmptyMethod"));
        assertEquals(List.of(), found("SameParameterValue"));
        assertEquals(
                List.of("8:9 complexity/UnusedReturnValue Return value of 'g()' is never used"),
                found("UnusedReturnValue")
        );
    }
}
