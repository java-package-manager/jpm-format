package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.RuleTester;
import dev.jpm.format.api.Severity;
import dev.jpm.format.rules.AutoCloseableResource;
import dev.jpm.format.rules.ClassCanBeRecord;
import dev.jpm.format.rules.LocalCanBeFinal;
import dev.jpm.format.rules.MathClampMigration;
import dev.jpm.format.rules.MissingSerialAnnotation;
import dev.jpm.format.rules.MissingSinceTag;
import dev.jpm.format.rules.NonJavadocComment;
import dev.jpm.format.rules.NullnessAnnotations;
import dev.jpm.format.rules.RedundantSuppression;
import dev.jpm.format.rules.TodoComment;
import dev.jpm.format.rules.UnusedAssignment;
import dev.jpm.format.rules.UnusedParameter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lint rules added after {@link RulesTest} grew long.
 */
class LintRulesTest {
    @Test
    void unusedParametersOfPrivateMethodsAndTheirCalls() {
        String in = """
                class A {
                    /**
                     * Adds.
                     *
                     * @param a the first
                     * @param b not used,
                     *     really
                     * @return the sum
                     */
                    private int add(int a, int b) { return a + a; }
                    int f() { return add(1, 2) + add(3, 4); }
                    private void g(int used, int q) { System.out.println(used); }
                    void h() { g(1, compute()); }
                    int compute() { return 0; }
                    private void k(int x) {}
                    Runnable r = () -> k(1);
                    java.util.function.IntConsumer c = this::m;
                    private void m(int y) {}
                    private A(int z) {}
                    A() { this(5); }
                }
                """;
        for (RuleTester t : List.of(
                RuleTester.of(new UnusedParameter()),
                RuleTester.of(new UnusedParameter()).withTypes()
        )) {
            List<Finding> found = t.check(in);
            assertEquals(
                    List.of(
                            "10:32 correctness/UnusedParameter Parameter 'b' is never used",
                            "12:34 correctness/UnusedParameter Parameter 'q' is never used",
                            "15:24 correctness/UnusedParameter Parameter 'x' is never used",
                            "18:24 correctness/UnusedParameter Parameter 'y' is never used",
                            "19:19 correctness/UnusedParameter Parameter 'z' is never used"
                    ),
                    found.stream().map(Finding::brief).toList()
            );
            String fixed = found.getFirst().fix().apply(in);
            assertEquals("""
                    class A {
                        /**
                         * Adds.
                         *
                         * @param a the first
                         * @return the sum
                         */
                        private int add(int a) { return a + a; }
                        int f() { return add(1) + add(3); }
                    """, fixed.substring(0, fixed.indexOf("    private void g")));
            assertNull(found.get(1).fix(), "the argument calls a method");
            assertEquals(
                    "    private void k() {}\n    Runnable r = () -> k();\n",
                    found.get(2)
                            .fix()
                            .apply(in)
                            .lines()
                            .filter(l -> l.contains(" k("))
                            .map(l -> l + "\n")
                            .reduce("", String::concat)
            );
            assertNull(found.get(3).fix(), "a method reference names it");
            assertNull(found.get(4).fix(), "two constructors would have the same parameters");
        }
    }

    @Test
    void unusedAssignmentsInTheBlockThatDeclaresTheVariable() {
        RuleTester t = RuleTester.of(new UnusedAssignment());
        String in = """
                class A {
                    int f(boolean c) {
                        int x = 0;
                        x = 5;
                        int y = compute();
                        y = 2;
                        System.out.println(x + y);
                        x = 7;
                        int z = 1;
                        if (c) z = 2;
                        int w = 1;
                        w += 2;
                        return z + w;
                    }
                    int compute() { return 0; }
                }
                """;
        List<Finding> found = t.check(in);
        assertEquals(
                List.of(
                        "3:17 suspicious/UnusedAssignment Initializer of 'x' is never used: it is assigned again "
                                + "before it is read",
                        "5:17 suspicious/UnusedAssignment Initializer of 'y' is never used: it is assigned again "
                                + "before it is read",
                        "8:9 suspicious/UnusedAssignment The value assigned to 'x' is never used"
                ),
                found.stream().map(Finding::brief).toList()
        );
        String fixed = found.getFirst().fix().apply(in);
        assertEquals("        int x;\n", fixed.lines().toList().get(2) + "\n");
        assertNull(found.get(1).fix(), "compute() may have side effects");
        assertEquals(List.of(), found.get(2).fix().apply(in).lines().filter(l -> l.contains("x = 7")).toList());
    }

    @Test
    void classesThatOnlyHoldDataCanBeRecords() {
        RuleTester t = RuleTester.of(new ClassCanBeRecord());
        String in = """
                import java.util.Objects;

                public final class Point {
                    private final int x;
                    private final int y;

                    public Point(int x, int y) {
                        this.x = x;
                        this.y = y;
                    }

                    public int x() {
                        return x;
                    }

                    public int getY() {
                        return y;
                    }

                    @Override
                    public boolean equals(Object o) {
                        return o instanceof Point p && p.x == x && p.y == y;
                    }

                    @Override
                    public int hashCode() {
                        return Objects.hash(x, y);
                    }
                }
                """;
        List<Finding> found = t.check(in);
        assertEquals(
                List.of("3:20 style/ClassCanBeRecord Class 'Point' can be a record"),
                found.stream().map(Finding::brief).toList()
        );
        assertEquals("""
                import java.util.Objects;

                public record Point(int x, int y) {


                    public int getY() {
                        return y;
                    }

                    @Override
                    public boolean equals(Object o) {
                        return o instanceof Point p && p.x == x && p.y == y;
                    }

                    @Override
                    public int hashCode() {
                        return Objects.hash(x, y);
                    }
                }
                """, found.getFirst().fix().apply(in).replaceAll("\\n\\s*\\n(\\s*\\n)+", "\n\n\n"));
        assertEquals(List.of(), t.findings("""
                final class NoEquals { private final int x; NoEquals(int x) { this.x = x; } int x() { return x; } }
                final class Mutable { private int x; Mutable(int x) { this.x = x; }
                  public boolean equals(Object o) { return false; } public int hashCode() { return 0; } }
                class NotFinal { private final int x; NotFinal(int x) { this.x = x; }
                  public boolean equals(Object o) { return false; } public int hashCode() { return 0; } }
                final class Work { private final int x; Work(int x) { this.x = x; } void run() {}
                  public boolean equals(Object o) { return false; } public int hashCode() { return 0; } }
                """), "no equals, a mutable field, not final, another method");
    }

    @Test
    void autoCloseablesNeverClosed() {
        RuleTester t = RuleTester.of(new AutoCloseableResource()).withTypes();
        assertEquals(
                List.of("5:25 correctness/AutoCloseableResource 'FileInputStream' is never closed: use "
                        + "try-with-resources"),
                t.findings("""
                        import java.io.*;

                        class A {
                            int f() throws IOException {
                                FileInputStream in = new FileInputStream("a");
                                int b = in.read();
                                FileInputStream closed = new FileInputStream("b");
                                closed.close();
                                FileInputStream passed = new FileInputStream("c");
                                use(passed);
                                try (FileInputStream ok = new FileInputStream("d")) { ok.read(); }
                                ByteArrayOutputStream memory = new ByteArrayOutputStream();
                                memory.write(1);
                                return b;
                            }
                            void use(InputStream in) {}
                        }
                        """)
        );
    }

    @Test
    void whatTheJdkOpensIsClosed() {
        RuleTester t = RuleTester.of(new AutoCloseableResource()).withTypes();
        String opened = " opens is never closed: use try-with-resources";
        assertEquals(
                List.of(
                        "11:24 correctness/AutoCloseableResource What 'Files.walk()'" + opened,
                        "12:24 correctness/AutoCloseableResource What 'Files.lines()'" + opened,
                        "14:9 correctness/AutoCloseableResource What 'new FileInputStream()'" + opened,
                        "15:25 correctness/AutoCloseableResource The threads of 'pool' never end: use "
                                + "try-with-resources or "
                                + "'shutdown()'",
                        "17:15 correctness/AutoCloseableResource What 'Arena.ofConfined()'" + opened
                ),
                t.findings("""
                        import java.io.*;
                        import java.lang.foreign.*;
                        import java.nio.file.*;
                        import java.util.*;
                        import java.util.concurrent.*;
                        import java.util.stream.*;

                        class A {
                            Stream<Path> kept(Path p) throws IOException { return Files.walk(p).filter(Files::isRegularFile); }
                            List<Path> f(Path p) throws IOException {
                                List<Path> l = Files.walk(p).filter(Files::isRegularFile).toList();
                                Stream<String> lines = Files.lines(p);
                                long n = lines.count();
                                new FileInputStream("a").readAllBytes();
                                ExecutorService pool = Executors.newFixedThreadPool(2);
                                pool.submit(() -> 1);
                                Arena arena = Arena.ofConfined();
                                arena.allocate(8);
                                try (Stream<Path> s = Files.list(p)) { s.forEach(System.out::println); }
                                ExecutorService ended = Executors.newFixedThreadPool(2);
                                ended.shutdown();
                                Files.newBufferedReader(p).lines().iterator();
                                "a b".lines().toList();
                                return l;
                            }
                        }
                        """)
        );
    }

    @Test
    void serializationMembersWithoutSerial() {
        String in = """
                import java.io.*;

                class A implements Serializable {
                    private static final long serialVersionUID = 1L;
                    @Serial
                    private void writeObject(ObjectOutputStream out) throws IOException {}
                    private Object readResolve() { return this; }
                    private static final long other = 1L;
                }
                """;
        RuleTester t = RuleTester.of(new MissingSerialAnnotation());
        List<Finding> found = t.check(in);
        assertEquals(
                List.of(
                        "4:5 style/MissingSerialAnnotation 'serialVersionUID' is a serialization member without "
                                + "@Serial",
                        "7:5 style/MissingSerialAnnotation 'readResolve()' is a serialization member without @Serial"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertEquals("""
                import java.io.*;

                class A implements Serializable {
                    @Serial
                    private static final long serialVersionUID = 1L;
                """, found.getFirst()
                .fix()
                .apply(in)
                .substring(0, found.getFirst().fix().apply(in).indexOf("    @Serial\n    private void")));
    }

    @Test
    void unusedSuppressionsOfJpmFormatsOwnRules() {
        List<String> found = RuleTester.withBuiltins()
                .findings("""
                        class A {
                            @SuppressWarnings("BareJavadocUrl")
                            void f() {}

                            /** See https://example.com. */
                            @SuppressWarnings({"BareJavadocUrl", "unused"})
                            void g() {}

                            @SuppressWarnings("MissingOverrideAnnotation")
                            void h() {}

                            //noinspection NonJavadocComment
                            int x;
                        }
                        """)
                .stream()
                .filter(f -> f.contains("suppressions/"))
                .toList();
        assertEquals(
                List.of("2:23 suppressions/UnusedSuppression Unused suppression: BareJavadocUrl reports nothing here"),
                found,
                "not: one that suppresses, an IntelliJ name, a rule that is off"
        );
    }

    @Test
    void redundantSuppressionJudgesJavacsOtherKeys() {
        RuleTester t = RuleTester.of(new RedundantSuppression()).withTypes();
        assertEquals(
                List.of(
                        "5:23 complexity/RedundantSuppression Redundant suppression: javac reports no cast warning "
                                + "here",
                        "11:23 complexity/RedundantSuppression Redundant suppression: javac reports no deprecation "
                                + "warning here",
                        "14:23 complexity/RedundantSuppression Redundant suppression: javac reports no rawtypes "
                                + "warning here",
                        "32:23 complexity/RedundantSuppression Redundant suppression: javac reports no rawtypes "
                                + "warning here"
                ),
                t.findings("""
                        class A {
                            @SuppressWarnings("cast")
                            String a() { return (String) "x"; }

                            @SuppressWarnings("cast")
                            String b() { return "x"; }

                            @SuppressWarnings("deprecation")
                            int c() { return new java.util.Date().getYear(); }

                            @SuppressWarnings("deprecation")
                            int d() { return 1; }

                            @SuppressWarnings("rawtypes")
                            int e() { return 1; }

                            @SuppressWarnings("rawtypes")
                            java.util.List f() { return null; }

                            @SuppressWarnings("rawtypes")
                            int g(Object o) { return ((java.util.List) o).size(); }

                            @SuppressWarnings("rawtypes")
                            boolean h(Object o) { return o instanceof java.util.Map.Entry; }

                            @SuppressWarnings("rawtypes")
                            Object i() { return new java.util.List[1]; }

                            @SuppressWarnings("rawtypes")
                            Object j(java.util.Map<String, java.util.List> m) { return m; }

                            @SuppressWarnings("rawtypes")
                            Object k(java.util.Map.Entry<String, ?> e) { return java.util.List.of(e, java.util.List.class, new java.util.ArrayList<>()); }
                        }
                        """)
        );
    }

    @Test
    void localCanBeFinalWhenJavacSaysAVariableIsAssignedOnce() {
        RuleTester t = RuleTester.of(new LocalCanBeFinal())
                .withTypes()
                .config("{\"linter\": {\"rules\": {\"style\": {\"LocalCanBeFinal\": \"warn\"}}}}");
        String in = """
                class A {
                    int f(final boolean c) {
                        int x;
                        if (c) x = 1; else x = 2;
                        int y;
                        y = 1;
                        y = 2;
                        int z;
                        for (int i = 0; i < 3; i++) z = i;
                        return x + y;
                    }
                }
                """;
        List<Finding> found = t.check(in);
        assertEquals(
                List.of("3:13 style/LocalCanBeFinal Variable 'x' can be final"),
                found.stream().map(Finding::brief).toList(),
                "not: assigned twice, assigned in a loop"
        );
        assertEquals("        final int x;", found.getFirst().fix().apply(in).lines().toList().get(2));
        assertEquals(
                List.of(),
                RuleTester.of(new LocalCanBeFinal())
                        .config("{\"linter\": {\"rules\": {\"style\": {\"LocalCanBeFinal\": \"warn\"}}}}")
                        .findings(in),
                "without types"
        );
    }

    @Test
    void maxOfMinIsMathClamp() {
        String in = """
                class A {
                    static final int TOP = 10;
                    interface P { int blockY(); }
                    void f(P from, P to, int floor, int ceiling, long l, double d, int i) {
                        final int minY = Math.max(floor, Math.min(from.blockY(), to.blockY()));
                        final int maxY = Math.min(ceiling, Math.max(from.blockY(), to.blockY()));
                        int a = Math.min(Math.max(0, i), TOP);
                        double b = Math.max(Math.min(d, 1.0), -1.0);
                        long c = Math.max(0, Math.min(l, 10));
                        int e = Math.max(10, Math.min(i, 0));
                        int g = Math.max(i++, Math.min(from.blockY(), ceiling));
                        int h = Math.max(1, Math.max(i, 2));
                    }
                }
                """;
        List<Finding> found = RuleTester.of(new MathClampMigration()).withTypes().check(in);
        assertEquals(
                List.of(
                        "5:26 style/MathClampMigration 'Math.max(floor, Math.min(from.blockY(), to.blockY()))' can be "
                                + "replaced with"
                                + " 'Math.clamp(from.blockY(), floor, to.blockY())'",
                        "6:26 style/MathClampMigration 'Math.min(ceiling, Math.max(from.blockY(), to.blockY()))' can "
                                + "be replaced"
                                + " with 'Math.clamp(from.blockY(), to.blockY(), ceiling)'",
                        "7:17 style/MathClampMigration 'Math.min(Math.max(0, i), TOP)' can be replaced with "
                                + "'Math.clamp(i, 0, TOP)'",
                        "8:20 style/MathClampMigration 'Math.max(Math.min(d, 1.0), -1.0)' can be replaced with "
                                + "'Math.clamp(d, -1.0, 1.0)'",
                        "11:17 style/MathClampMigration 'Math.max(i++, Math.min(from.blockY(), ceiling))' can be "
                                + "replaced with"
                                + " 'Math.clamp(from.blockY(), i++, ceiling)'"
                ),
                found.stream().map(Finding::brief).toList()
        );
        String fixed = Fix.apply(
                in,
                found.stream()
                        .filter(f -> f.fix() != null)
                        .flatMap(f -> f.fix().edits().stream())
                        .toList()
        );
        assertTrue(fixed.contains("final int minY = Math.clamp(from.blockY(), floor, to.blockY());"), fixed);
        assertTrue(fixed.contains("int a = Math.clamp(i, 0, TOP);"), fixed);
        assertNull(found.get(4).fix(), "i++ would run after blockY()");
        assertTrue(RuleTester.of(new MathClampMigration()).check(in).isEmpty(), "needs types");
    }

    @Test
    void nullnessAnnotationsOfAnotherLibraryMoveToJSpecify() {
        String in = """
                import java.util.List;
                import org.jetbrains.annotations.NotNull;
                import org.jetbrains.annotations.Nullable;

                class A {
                    @Nullable String f(@NotNull List<@Nullable String> a) { return null; }
                    @org.jspecify.annotations.Nullable String g() { return null; }
                }
                """;
        List<Finding> found = RuleTester.of(new NullnessAnnotations()).check(in);
        assertEquals(
                List.of(
                        "6:5 style/NullnessAnnotations @Nullable is from org.jetbrains.annotations; the project uses"
                                + " org.jspecify.annotations (@Nullable)",
                        "6:24 style/NullnessAnnotations @NotNull is from org.jetbrains.annotations; the project uses"
                                + " org.jspecify.annotations (@NonNull)",
                        "6:38 style/NullnessAnnotations @Nullable is from org.jetbrains.annotations; the project uses"
                                + " org.jspecify.annotations (@Nullable)"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertEquals("""
                import java.util.List;
                import org.jspecify.annotations.NonNull;
                import org.jspecify.annotations.Nullable;

                class A {
                    @Nullable String f(@NonNull List<@Nullable String> a) { return null; }
                    @org.jspecify.annotations.Nullable String g() { return null; }
                }
                """, found.getFirst().fix().apply(in));
        String array = "import javax.annotation.Nullable;\nclass A { @Nullable String[] f() { return null; } }\n";
        assertNull(
                RuleTester.of(new NullnessAnnotations()).check(array).getFirst().fix(),
                "on an array, a type-use annotation would mean the elements"
        );
        RuleTester any = RuleTester.of(new NullnessAnnotations())
                .config(
                        "{\"linter\": {\"rules\": {\"style\": {\"NullnessAnnotations\": {\"level\": \"warn\","
                                + " \"options\": {\"preferred\": \"any\"}}}}}}"
                );
        assertEquals(
                List.of("7:5 style/NullnessAnnotations Nullness annotation from org.jspecify.annotations in a file"
                        + " that also uses org.jetbrains.annotations"),
                any.check(in).stream().map(Finding::brief).toList()
        );
        RuleTester jetbrains = RuleTester.of(new NullnessAnnotations())
                .config(
                        "{\"linter\": {\"rules\": {\"style\": {\"NullnessAnnotations\": {\"level\": \"warn\","
                                + " \"options\": {\"preferred\": \"jetbrains\"}}}}}}"
                );
        assertEquals(1, jetbrains.check(in).size());
    }

    @Test
    void todoComments() {
        String in = """
                /**
                 * Adds. TODO: overflow
                 * and more
                 * fixme later */
                class A {
                    //TODO
                    int a; // see below, Todo(ann) rename, FIXME too
                    /* FIXME one */
                    /*
                     * TODO two
                     * todo three
                     */
                    int b;
                    /// TODO markdown
                    int c;
                }
                """;
        List<Finding> found = RuleTester.of(new TodoComment()).check(in);
        assertEquals(
                List.of(
                        "2:10 style/TodoComment Unresolved TODO: overflow",
                        "4:4 style/TodoComment Unresolved fixme later",
                        "6:7 style/TodoComment Unresolved TODO",
                        "7:26 style/TodoComment Unresolved Todo(ann) rename, FIXME too",
                        "8:8 style/TodoComment Unresolved FIXME one",
                        "10:8 style/TodoComment Unresolved TODO two",
                        "11:8 style/TodoComment Unresolved todo three",
                        "14:9 style/TodoComment Unresolved TODO markdown"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertTrue(found.stream().allMatch(f -> f.severity() == Severity.WARN && f.fix() == null));
        assertEquals("TODO", in.substring(found.getFirst().start(), found.getFirst().end()));
        assertEquals("fixme", in.substring(found.get(1).start(), found.get(1).end()));
        assertEquals(
                List.of("1:4 style/TodoComment Unresolved TODO a", "2:4 style/TodoComment Unresolved FIXME b"),
                RuleTester.of(new TodoComment()).findings("/* TODO a\r\n * FIXME b */\r\nclass A {}\r\n")
        );
    }

    @Test
    void todoOutsideCommentsAndInsideOtherWordsIsNotReported() {
        assertEquals(
                List.of(),
                RuleTester.of(new TodoComment()).findings("""
                        /**
                         * Runs {@code //TODO}, {@link #todo}, <code>FIXME</code>, <a href="todo.html">it</a> and
                         * {@code a {
                         * TODO }}.
                         * <pre>
                         * FIXME
                         * </pre>
                         *
                         * @param <T> any
                         * @see #todo
                         */
                        class A<T> {
                            // TODO_LIST todos mytodo $todo todo1 fixmes prefixme \u00e9todo
                            String s = "// TODO no";
                            String t = \"""
                                // FIXME no
                                /* TODO no */
                                \""";
                            char c = '"'; int todo;
                            /// Calls `todo` first.
                            void todo() { int fixme = todo; }
                            /** @param todo what is left */
                            void f(int todo) {}
                        }
                        """)
        );
    }

    @Test
    void todoCommentsCanBeSuppressed() {
        RuleTester t = RuleTester.withBuiltins();
        assertEquals(
                List.of("8:8 style/TodoComment Unresolved TODO reported"),
                t.findings("""
                        class A {
                            // jpm-ignore lint/style/TodoComment: this TODO waits for a release
                            // TODO kept
                            int a;
                            //noinspection TodoComment
                            // FIXME kept
                            int b;
                            // TODO reported
                            int c;
                        }
                        """)
                        .stream()
                        .filter(f -> f.contains("TodoComment") || f.contains("suppressions/"))
                        .toList()
        );
    }

    @Test
    void nonJavadocCommentIgnoresTodoComments() {
        String in = """
                class A {
                    // TODO kept
                    int a; // fixme kept
                    /*
                     * Several lines,
                     * TODO in one of them
                     */
                    int b;
                    // gone, about TODO_LIST
                    int c;
                }
                """;
        for (String todo : List.of("warn", "off")) {
            RuleTester t = RuleTester.of(new NonJavadocComment(), new TodoComment())
                    .config(
                            "{\"linter\": {\"rules\": {\"style\": {\"NonJavadocComment\": \"error\", \"TodoComment\": "
                                    + "\""
                                    + todo + "\"}}}}"
                    );
            List<Finding> found = t.check(in);
            List<Finding> comments = found.stream()
                    .filter(f -> f.rule().equals("NonJavadocComment"))
                    .toList();
            assertEquals(
                    List.of("9:5 style/NonJavadocComment Comment that is not Javadoc"),
                    comments.stream().map(Finding::brief).toList()
            );
            assertEquals(in.replace("    // gone, about TODO_LIST\n", ""), comments.getFirst().fix().apply(in));
            assertEquals(
                    todo.equals("warn") ? List.of(2, 3, 6) : List.of(),
                    found.stream().filter(f -> f.rule().equals("TodoComment")).map(Finding::line).toList()
            );
        }
    }

    private static RuleTester missingSince() {
        return RuleTester.of(new MissingSinceTag())
                .config("{\"linter\": {\"rules\": {\"style\": {\"MissingSinceTag\": \"warn\"}}}}");
    }

    @Test
    void javadocWithoutSinceOfEveryKindOfDeclaration() {
        String in = """
                /** A class.
                 * @since 1.0 */
                public class A {
                    /** A field. */
                    int x, y;
                    /** Annotated. */
                    @SuppressWarnings("z") private int z;
                    /** A constructor. */
                    A() {}
                    /**
                     * A method.
                     *
                     * @return one
                     */
                    int f() { return 1; }
                    /** An enum. */
                    enum E {
                        /** A constant. */
                        ONE,
                        /** With a body. */
                        TWO {}
                    }
                    /** A record. */
                    record R(/** A component. */ int c) {
                        /** A static field. */
                        static int s;
                        /** A compact constructor. */
                        R {}
                    }
                    /** An interface. */
                    interface I {}
                    /** An annotation. */
                    @interface N {
                        /** An element. */
                        int value();
                    }
                }
                """;
        assertEquals(List.of(), RuleTester.of(new MissingSinceTag()).findings(in), "nothing is exported");
        List<Finding> found = missingSince().check(in);
        assertEquals(
                List.of(
                        "5:9 x",
                        "7:40 z",
                        "9:5 A",
                        "15:9 f",
                        "17:10 E",
                        "19:9 ONE",
                        "21:9 TWO",
                        "24:12 R",
                        "26:20 s",
                        "28:9 R",
                        "31:15 I",
                        "33:16 N",
                        "35:13 value"
                ),
                found.stream()
                        .map(f -> f.brief()
                                .replaceAll(" style/MissingSinceTag Javadoc of '(.*)' has no @since tag", " $1"))
                        .toList()
        );
        assertTrue(found.stream().allMatch(f -> f.fix() == null), "the version is not known");
    }

    @Test
    void javadocWithoutSinceOfPackagesAndModules() {
        RuleTester info = missingSince().path("src/a/b/package-info.java");
        assertEquals(
                List.of("3:9 style/MissingSinceTag Javadoc of 'a.b' has no @since tag"),
                info.findings("/** Docs. */\n@Deprecated\npackage a.b;\n")
        );
        assertEquals(
                List.of("2:9 style/MissingSinceTag Javadoc of 'a.b' has no @since tag"),
                info.findings("/** Docs. */\npackage a.b;\n")
        );
        assertEquals(List.of(), info.findings("/** @since 1.0 */\npackage a.b;\n"));
        assertEquals(List.of(), info.findings("package a.b;\n"));
        assertEquals(
                List.of(),
                missingSince().path("src/a/b/A.java").findings("/** License. */\npackage a.b;\nclass A {}\n"),
                "Javadoc reads it only in package-info.java"
        );

        RuleTester module = missingSince().path("src/module-info.java");
        assertEquals(
                List.of("2:8 style/MissingSinceTag Javadoc of 'a.b' has no @since tag"),
                module.findings("/** Docs. */\nmodule a.b {}\n")
        );
        assertEquals(
                List.of("2:13 style/MissingSinceTag Javadoc of 'a.b' has no @since tag"),
                module.findings("/** Docs. */\nopen module a.b {}\n")
        );
        assertEquals(
                List.of("3:13 style/MissingSinceTag Javadoc of 'a.b' has no @since tag"),
                module.findings("/** Docs. */\n@Deprecated\nopen module a.b {}\n")
        );
        assertEquals(List.of(), module.findings("/**\n * Docs.\n *\n * @since 1.0\n */\nopen module a.b {}\n"));
        assertEquals(List.of(), module.findings("module a.b {}\n"));
    }

    @Test
    void javadocThatNeedsNoSince() {
        assertEquals(
                List.of(),
                missingSince().findings("""
                        /**
                         * Has {@link #f()} and the tag.
                         *
                         * @author me
                         * @since 1.0
                         */
                        class A implements Runnable {
                            int noJavadoc;
                            /* a block comment */
                            int block;
                            // a line comment
                            void line() {}
                            /** Runs. */
                            @Override
                            public void run() {}
                            /** {@inheritDoc} */
                            public String toString() { return ""; }
                            /**
                             * {@inheritDoc}
                             */
                            public int hashCode() { return 1; }
                            /** Between. @since 1 is prose here.
                            @since 1.1 */
                            void noAsterisks() {}
                            /** An unclosed {@code tag.
                             * @since 1.1 */
                            void unclosed() {}
                            /** @since 1.2 */ // why
                            void commentBetween() {}
                            /** An initializer. */
                            { block = 1; }
                            /** Suppressed. */
                            @SuppressWarnings("MissingSinceTag")
                            void suppressed() {}
                            void body() {
                                /** A local variable. */
                                int local = 0;
                            }
                        }
                        """)
        );
    }

    @Test
    void sinceThatIsNotABlockTag() {
        assertEquals(
                List.of("3:10 f", "7:10 g", "13:10 h", "19:10 i", "23:10 j", "25:10 k"),
                missingSince()
                        .findings("""
                                class A {
                                    /** Here @since 1.0 is prose. */
                                    void f() {}
                                    /**
                                     * Write {@code
                                     * @since 1.0} in Javadoc. */
                                    void g() {}
                                    /**
                                     * {@snippet :
                                     * class B { void b() {} }
                                     * @since 1.0
                                     * } */
                                    void h() {}
                                    /**
                                     * See the tag:
                                     * {@literal @since} and
                                     * @sinceForever 1
                                     */
                                    void i() {}
                                    /**
                                     * {@inheritDoc}
                                     * And more. */
                                    void j() {}
                                    /***/ /** Two. */
                                    void k() {}
                                }
                                """)
                        .stream()
                        .map(f -> f.replaceAll(" style/MissingSinceTag Javadoc of '(.*)' has no @since tag", " $1"))
                        .toList()
        );
    }
}
