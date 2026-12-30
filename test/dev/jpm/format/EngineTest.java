package dev.jpm.format;

import dev.jpm.api.model.Problem;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Formatter;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.RuleTester;
import dev.jpm.format.api.Rules;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.rules.JavaFormat;
import dev.jpm.format.rules.PointlessBooleanExpression;
import dev.jpm.format.rules.UnusedLocalVariable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineTest {
    @TempDir
    Path dir;

    private Path write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    private Workspace open() {
        return Workspace.open(dir, Project.untyped(dir, "test"), false, w -> {
        });
    }

    record Named(String id) implements Lint {
        @Override
        public void check(Context ctx) {
        }
    }

    @Test
    void rulesAreOrderedByAddBeforeAndAddAfter() {
        Rules r = new Rules().add(new Named("A")).add(new Named("C"));
        r.addBefore("C", new Named("B")).addAfter("C", new Named("D"));
        assertEquals(List.of("A", "B", "C", "D"), r.all().stream().map(Lint::id).toList());
        assertThrows(IllegalArgumentException.class, () -> r.addBefore("Nope", new Named("E")));
        assertThrows(IllegalArgumentException.class, () -> r.add(new Named("A")));
        assertThrows(IllegalArgumentException.class, () -> r.add(new Named("bad id")));
    }

    @Test
    void defaultMetadata() {
        Lint l = new Named("X");
        assertEquals("custom", l.category());
        assertEquals(Severity.WARN, l.severity());
        assertEquals(Severity.ERROR, new Upper().severity());
    }

    /**
     * Upper-cases {@code // todo}; a formatter with the built-in check.
     */
    static final class Upper implements Formatter {
        @Override
        public String id() {
            return "UpperTodo";
        }

        @Override
        public String format(Context ctx) {
            return ctx.source().replace("// todo", "// TODO");
        }
    }

    /**
     * Runs after JavaFormat and undoes one of its choices on purpose.
     */
    static final class NoSpaceAfterIf implements Formatter {
        @Override
        public String id() {
            return "NoSpaceAfterIf";
        }

        @Override
        public String format(Context ctx) {
            return ctx.source().replace("if (", "if(");
        }
    }

    @Test
    void checkJudgesTheWholePipeline() {
        RuleTester t = RuleTester.withBuiltins(new NoSpaceAfterIf());
        String formatted = t.format("class A { void f(boolean b) { if (b) { g(); } } void g() { } }");
        assertTrue(formatted.contains("        if(b) {\n            g();\n        }\n"), formatted);
        assertEquals(List.of(), t.findings(formatted));
        String unformatted = formatted.replace("    void f", "  void f");
        assertEquals(List.of("2:1 format/JavaFormat Code is not formatted"), t.findings(unformatted));
        String spaced = formatted.replace("if(b)", "if (b)");
        assertEquals(List.of("3:1 custom/NoSpaceAfterIf Code is not formatted"), t.findings(spaced));
    }

    @Test
    void formattersAreAlsoLinters() {
        RuleTester t = RuleTester.of(new Upper());
        String in = "class A {\n    // todo one\n    int x;\n}\n";
        List<Finding> fs = t.check(in);
        assertEquals(1, fs.size());
        assertEquals("2:1 custom/UpperTodo Code is not formatted", fs.getFirst().brief());
        assertEquals(Severity.ERROR, fs.getFirst().severity());
        assertEquals("class A {\n    // TODO one\n    int x;\n}\n", fs.getFirst().fix().apply(in));
        assertEquals("class A {\n    // TODO one\n    int x;\n}\n", t.format(in));
    }

    @Test
    void nonIdempotentFormattersAreReportedInDebugMode() {
        Formatter grows = new Formatter() {
            @Override
            public String id() {
                return "Grows";
            }

            @Override
            public String format(Context ctx) {
                return ctx.source() + "//\n";
            }
        };
        List<String> fs = RuleTester.of(grows).findings("class A {}\n");
        assertTrue(
                fs.stream().anyMatch(s -> s.contains("internal/NotIdempotent Grows is not idempotent")),
                fs.toString()
        );
    }

    @Test
    void brokenFormatterOutputIsDropped() {
        Formatter breaks = new Formatter() {
            @Override
            public String id() {
                return "Breaks";
            }

            @Override
            public String format(Context ctx) {
                return ctx.source().replace("}", "");
            }
        };
        RuleTester t = RuleTester.of(breaks);
        assertEquals("class A {}\n", t.format("class A {}\n"));
    }

    @Test
    void rangeFormattingChangesOnlyTheLinesItTouches() throws IOException {
        String text = "class A {\n  void f() {\n  int x=1;\n  }\n    void g() {\n  int y=2;\n      }\n}\n";
        int start = text.indexOf("int y");
        String out = open().engine.formatRange("src/A.java", text, start, start + 3);
        assertEquals(
                "class A {\n  void f() {\n  int x=1;\n  }\n    void g() {\n        int y = 2;\n      }\n}\n",
                out,
                "the line is indented from the lines around it as they are"
        );
        assertEquals(text.replace("int y=2;", "int y = 2;").replace("\n  int y", "\n        int y"), out);
    }

    @Test
    void invisibleDifferencesAreNamed() {
        RuleTester t = RuleTester.of(new JavaFormat());
        assertEquals(
                List.of("4:1 format/JavaFormat Missing newline at end of file"),
                t.findings("@NullMarked\npackage p;\n\nimport org.jspecify.annotations.NullMarked;")
        );
        assertEquals(List.of("3:1 format/JavaFormat Trailing whitespace"), t.findings("class A {\n    int a;\n}   \n"));
        Formatter lf = new Formatter() {
            @Override
            public String id() {
                return "Lf";
            }

            @Override
            public String format(Context ctx) {
                return ctx.source().replace("\r\n", "\n");
            }
        };
        assertEquals(
                List.of("1:1 custom/Lf Line endings should be LF"),
                RuleTester.of(lf).findings("class A {\r\n}\r\n")
        );
    }

    @Test
    void crlfFilesKeepTheirLineEndings() {
        String out = RuleTester.withBuiltins()
                .config("{\"java\": {\"licenseHeader\": \"Acme\\n\\nMIT\"}}")
                .format("import b.B;\r\nimport java.util.List;\r\nimport a.A;\r\nclass C { A a; B b; List<A> l; }\r\n");
        assertEquals(
                "/*\r\nAcme\r\n\r\nMIT\r\n*/\r\n\r\nimport a.A;\r\nimport b.B;\r\n\r\nimport java.util.List;\r\n\r\n"
                        + "class C {\r\n    A a;\r\n    B b;\r\n    List<A> l;\r\n}\r\n",
                out
        );
    }

    @Test
    void typeAwareRulesWorkInModularProjects() throws IOException {
        write("src/module-info.java", "module com.acme {\n    exports com.acme;\n}\n");
        String code = "package com.acme;\n\npublic class Thing implements Comparable<Thing> {\n"
                + "    public int compareTo(Thing o) {\n        return 0;\n    }\n}\n";
        write("src/com/acme/Thing.java", code);
        write("test/com/acme/ThingTest.java", code.replace("Thing", "ThingTest"));
        Project typed = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of())),
                null
        );
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        PrintStream err = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
            for (String rel : List.of("src/com/acme/Thing.java", "test/com/acme/ThingTest.java")) {
                List<String> fs = ws.engine.run(rel, Files.readString(dir.resolve(rel)), Engine.Mode.CHECK)
                        .findings()
                        .stream()
                        .map(Finding::brief)
                        .toList();
                assertEquals(
                        List.of("4:16 style/MissingOverrideAnnotation Method 'compareTo' overrides a supertype method"
                                + " but has no @Override"),
                        fs,
                        rel
                );
            }
            assertEquals(
                    List.of(),
                    ws.engine.run(
                                    "src/module-info.java",
                                    Files.readString(dir.resolve("src/module-info.java")),
                                    Engine.Mode.CHECK
                            )
                            .findings()
            );
        } finally {
            System.setErr(err);
        }
        assertEquals("", captured.toString(StandardCharsets.UTF_8), "javac must not print to stderr");
    }

    @Test
    void projectWideRulesSeeEveryFileOfTheProject() throws IOException {
        write(
                "jpm-format.jsonc",
                "{ \"linter\": { \"rules\": { \"style\": { \"WeakerAccess\": \"warn\" },"
                        + " \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }"
        );
        write("src/a/Shape.java", """
                package a;

                public class Shape implements Runnable {
                    public int sides = 3;
                    public static final int MAX = 10;

                    /** Not used. */
                    public void unused() {
                    }

                    public int area() {
                        return helper() * sides;
                    }

                    public int helper() {
                        return 1;
                    }

                    void tidy() {
                        tidy();
                    }

                    public void run() {
                    }

                    public static void main(String[] args) {
                    }
                }
                """);
        write("src/a/User.java", """
                package a;

                class User {
                    int f(Shape s) {
                        return s.area() + Shape.MAX;
                    }
                }
                """);
        write("test/b/ShapeTest.java", """
                package b;

                class ShapeTest {
                    int g(a.Shape s) {
                        return s.sides;
                    }
                }
                """);
        Project typed = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of())),
                null
        );
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        Map<String, List<Finding>> found =
                ws.engine.projectFindings(List.of("src/a/Shape.java", "src/a/User.java"), Engine.Mode.CHECK);
        assertEquals(
                List.of("4:9 correctness/UnusedDeclaration Method 'f()' is never used"),
                found.get("src/a/User.java").stream().map(Finding::brief).toList()
        );
        List<Finding> shape = found.get("src/a/Shape.java");
        assertEquals(
                List.of(
                        "5:29 style/WeakerAccess Field 'MAX' can be package-private",
                        "8:17 correctness/UnusedDeclaration Method 'unused()' is never used",
                        "11:16 style/WeakerAccess Method 'area()' can be package-private",
                        "15:16 style/WeakerAccess Method 'helper()' can be private",
                        "19:10 correctness/UnusedDeclaration Method 'tidy()' is never used"
                ),
                shape.stream().map(Finding::brief).toList()
        );
        String text = Files.readString(dir.resolve("src/a/Shape.java"));
        String fixed = Fix.apply(text, shape.stream().flatMap(f -> f.fix().edits().stream()).toList());
        assertTrue(fixed.contains("    static final int MAX = 10;\n\n    int area()"), fixed);
        assertTrue(fixed.contains("    private int helper()"), fixed);
        write(
                "src/a/User.java",
                "package a;\n\nclass User {\n    // jpm-ignore lint/correctness/UnusedDeclaration: kept\n    public "
                        + "int x;\n}\n"
        );
        assertEquals(Map.of(), ws.engine.projectFindings(List.of("src/a/User.java"), Engine.Mode.CHECK));
        write("src/a/Broken.java", "package a;\n\nclass Broken { int f() { return missing(); } }\n");
        assertEquals(
                Map.of(),
                ws.engine.projectFindings(List.of("src/a/Shape.java"), Engine.Mode.CHECK),
                "an error may hide a use"
        );
        assertEquals(
                Map.of(),
                open().engine.projectFindings(List.of("src/a/Shape.java"), Engine.Mode.CHECK),
                "off by default and needs types"
        );
    }

    @Test
    void whatAModuleExportsIsNeverUnused() throws IOException {
        String members = "    public int open;\n    protected int sub;\n    int own;\n\n"
                + "    static class Hidden {\n        public int inner;\n    }\n}\n";
        write("src/module-info.java", "module m {\n    exports api;\n    opens data;\n}\n");
        for (String pkg : List.of("api", "data", "impl"))
            write("src/" + pkg + "/A.java", "package " + pkg + ";\n\npublic class A {\n" + members);
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Map<String, List<Finding>> found = Workspace.open(dir, typed, false, w -> {
        }).engine.projectFindings(
                List.of("src/api/A.java", "src/data/A.java", "src/impl/A.java"),
                Engine.Mode.CHECK
        );
        List<String> kept = List.of(
                "6:9 correctness/UnusedDeclaration Field 'own' is never used",
                "9:20 correctness/UnusedDeclaration Field 'inner' is never used"
        );
        assertEquals(kept, found.get("src/api/A.java").stream().map(Finding::brief).toList());
        assertEquals(kept, found.get("src/data/A.java").stream().map(Finding::brief).toList());
        assertEquals(4, found.get("src/impl/A.java").size(), "on by default");
    }

    private List<String> styles(Project.Module module, boolean all, String rel) throws IOException {
        Workspace ws = Workspace.open(dir, new Project(dir, List.of(module), null), false, w -> {
        });
        ws.engine.all = all;
        Set<String> rules = Set.of(
                "MissingSinceTag",
                "MissingSerialAnnotation",
                "MissingContract",
                "ReadWriteStringCanBeUsed",
                "PatternVariableCanBeUsed"
        );
        return ws.engine.run(rel, Files.readString(dir.resolve(rel)), Engine.Mode.CHECK)
                .findings()
                .stream()
                .filter(f -> rules.contains(f.rule()))
                .map(f -> f.line() + " " + f.rule())
                .toList();
    }

    @Test
    void sinceTagsAreAskedForWhereAModuleExports() throws IOException {
        Project.Module module = new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of());
        write("src/module-info.java", "/** Docs. */\nmodule m {\n    exports api;\n    exports friends to n;\n}\n");
        String code = """
                package %s;

                /** Docs. */
                public class A {
                    /** Docs. */
                    protected int open;
                    /** Docs. */
                    int own;
                    /** Docs. */
                    private int hidden;

                    /** Docs. */
                    public interface I {
                        /** Docs. */
                        void f();

                        /** Docs. */
                        class C {}
                    }

                    /** Docs. */
                    public enum E {
                        /** Docs. */
                        ONE;

                        /** Docs. */
                        E() {}
                    }

                    static class Hidden {
                        /** Docs. */
                        public int inner;
                    }

                    public Object g() {
                        return new Object() {
                            /** Docs. */
                            public int local;
                        };
                    }
                }
                """;
        for (String pkg : List.of("api", "friends", "impl")) {
            write("src/" + pkg + "/A.java", code.formatted(pkg));
            write("src/" + pkg + "/package-info.java", "/** Docs. */\npackage " + pkg + ";\n");
        }
        write("test/api/T.java", "package api;\n\n/** Docs. */\npublic class T {}\n");
        assertEquals(
                Stream.of(4, 6, 13, 15, 18, 22, 24).map(n -> n + " MissingSinceTag").toList(),
                styles(module, false, "src/api/A.java")
        );
        assertEquals(List.of("2 MissingSinceTag"), styles(module, false, "src/api/package-info.java"));
        assertEquals(List.of("2 MissingSinceTag"), styles(module, false, "src/module-info.java"));
        for (String rel : List.of(
                "src/impl/A.java",
                "src/impl/package-info.java",
                "src/friends/A.java",
                "test/api/T.java"
        ))
            assertEquals(List.of(), styles(module, false, rel), rel);
        assertEquals(12, styles(module, true, "src/impl/A.java").size());
        assertEquals(List.of("4 MissingSinceTag"), styles(module, true, "test/api/T.java"));
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"MissingSinceTag\": \"error\" } } } }");
        assertEquals(List.of(), styles(module, false, "src/impl/A.java"), "still only what is exported");
        write("src/module-info.java", "module m {\n}\n");
        assertEquals(List.of(), styles(module, false, "src/api/A.java"));
        Files.delete(dir.resolve("src/module-info.java"));
        assertEquals(12, styles(module, false, "src/impl/A.java").size(), "without a module, the config decides");
    }

    @Test
    void serialIsAskedForSinceJava14() throws IOException {
        write(
                "src/A.java",
                "class A implements java.io.Serializable {\n    private static final long serialVersionUID = 1;\n}\n"
        );
        for (Integer release : new Integer[]{null, 14, 11}) {
            Project.Module module =
                    new Project.Module(dir, List.of(dir.resolve("src")), List.of(), List.of(), null, release);
            assertEquals(
                    release != null && release < 14 ? List.of() : List.of("2 MissingSerialAnnotation"),
                    styles(module, false, "src/A.java")
            );
        }
    }

    @Test
    void whatANewerJavaHasIsOnlySuggestedWhereItIsUsed() throws IOException {
        write("src/A.java", """
                import java.nio.charset.StandardCharsets;
                import java.nio.file.Files;
                import java.nio.file.Path;

                class A {
                    String read(Path p) throws java.io.IOException {
                        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                    }

                    void run(Object o) {
                        if (o instanceof String) {
                            String s = (String) o;
                            s.length();
                        }
                    }
                }
                """);
        Map<Integer, List<String>> want = Map.of(
                8,
                List.of(),
                11,
                List.of("7 ReadWriteStringCanBeUsed"),
                17,
                List.of("7 ReadWriteStringCanBeUsed", "12 PatternVariableCanBeUsed")
        );
        for (int release : List.of(8, 11, 17)) {
            Project.Module module =
                    new Project.Module(dir, List.of(dir.resolve("src")), List.of(), List.of(), null, release);
            assertEquals(want.get(release), styles(module, false, "src/A.java"));
        }
    }

    @Test
    void contractsAreAskedForWhereAModuleExportsAndTheyCanBeWritten() throws IOException {
        Project.Module module = new Project.Module(dir, List.of(dir.resolve("src")), List.of());
        String code = """
                package %s;

                public final class A {
                    public static boolean open(Object o) {
                        return o == null;
                    }

                    static boolean own(Object o) {
                        return o == null;
                    }

                    private static boolean hidden(Object o) {
                        return o == null;
                    }

                    static final class Inner {
                        public static boolean inner(Object o) {
                            return o == null;
                        }
                    }
                }
                """;
        write("src/module-info.java", "module m {\n    exports api;\n}\n");
        write("src/api/A.java", code.formatted("api"));
        write("src/impl/A.java", code.formatted("impl"));
        assertEquals(List.of(), styles(module, false, "src/api/A.java"));
        assertEquals(List.of(), styles(module, true, "src/api/A.java"), "it cannot be written");
        write(
                "src/org/jetbrains/annotations/Contract.java",
                "package org.jetbrains.annotations;\n\npublic @interface Contract {\n    String value();\n}\n"
        );
        assertEquals(List.of("4 MissingContract"), styles(module, false, "src/api/A.java"));
        assertEquals(List.of(), styles(module, false, "src/impl/A.java"));
        List<String> every = List.of("4 MissingContract", "8 MissingContract", "17 MissingContract");
        assertEquals(every, styles(module, true, "src/impl/A.java"));
        Files.delete(dir.resolve("src/module-info.java"));
        assertEquals(List.of(), styles(module, false, "src/api/A.java"));
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"MissingContract\": \"warn\" } } } }");
        assertEquals(every, styles(module, false, "src/api/A.java"), "without a module, the config decides");
    }

    /**
     * Tests run on the class path, where they see modules of the JDK that the main module does not require.
     */
    @Test
    void testsOfAModuleSeeTheWholeJdk() throws IOException {
        write("src/module-info.java", "module m {\n}\n");
        write("src/a/A.java", "package a;\n\nclass A {\n    static int unused;\n}\n");
        write(
                "test/a/ATest.java",
                "package a;\n\nimport com.sun.net.httpserver.HttpServer;\n\nclass ATest {\n    private HttpServer s;\n"
                        + "    private java.sql.Connection c;\n}\n"
        );
        Project typed = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of())),
                null
        );
        List<String> warnings = new ArrayList<>();
        Map<String, List<Finding>> found = Workspace.open(dir, typed, false, warnings::add)
                .engine.projectFindings(List.of("src/a/A.java"), Engine.Mode.CHECK);
        assertEquals(List.of(), warnings);
        assertEquals(1, found.get("src/a/A.java").size());
    }

    /**
     * Fields of one declaration have one access and go together.
     */
    @Test
    void fieldsDeclaredTogetherAreJudgedTogether() throws IOException {
        write(
                "jpm-format.jsonc",
                "{ \"linter\": { \"rules\": { \"style\": { \"WeakerAccess\": \"warn\" },"
                        + " \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }"
        );
        write("src/a/A.java", """
                package a;

                public class A {
                    public int one, two;
                    public int three, four;
                    int five, six;

                    static int sum(A a) {
                        return a.one + a.two + a.three + a.four + a.five;
                    }
                }
                """);
        write(
                "src/b/B.java",
                "package b;\n\nclass B {\n    static int two = new a.A().two;\n    static int n = two + B.n;\n}\n"
        );
        write("src/a/C.java", "package a;\n\nclass C {\n    static int n = A.sum(null) + new A().four;\n}\n");
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        List<Finding> found = Workspace.open(dir, typed, false, w -> {
        })
                .engine.projectFindings(List.of("src/a/A.java"), Engine.Mode.CHECK)
                .get("src/a/A.java");
        assertEquals(
                List.of(
                        "5:16 style/WeakerAccess Field 'three' can be package-private",
                        "5:23 style/WeakerAccess Field 'four' can be package-private",
                        "6:9 style/WeakerAccess Field 'five' can be private",
                        "6:15 correctness/UnusedDeclaration Field 'six' is never used"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertNull(found.getLast().fix());
    }

    @Test
    void membersJUnitFindsByNameAreNeverUnused() throws IOException {
        write(
                "jpm-format.jsonc",
                "{ \"linter\": { \"rules\": { \"style\": { \"WeakerAccess\": \"warn\" },"
                        + " \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }"
        );
        for (String a : new String[]{
            "params.provider.MethodSource", "params.provider.FieldSource", "api.condition.EnabledIf",
            "api.condition.DisabledIf", "api.Test"
        }) {
            String pkg = "org.junit.jupiter." + a.substring(0, a.lastIndexOf('.'));
            String name = a.substring(a.lastIndexOf('.') + 1);
            boolean array = name.endsWith("Source");
            write(
                    "test/" + pkg.replace('.', '/') + "/" + name + ".java",
                    "package " + pkg + ";\n\n"
                            + "public @interface " + name + " {\n"
                            + (name.equals("Test")
                                    ? ""
                                    : "    String" + (array ? "[]" : "") + " value()" + (array ? " default {}" : "")
                                            + ";\n") + "}\n"
            );
        }
        write("test/junit/framework/TestCase.java", "package junit.framework;\n\npublic class TestCase {\n}\n");
        write("test/a/Factories.java", """
                package a;

                public class Factories {
                    public static java.util.List<String> shared() {
                        return java.util.List.of();
                    }

                    public static java.util.List<String> unused() {
                        return java.util.List.of();
                    }
                }
                """);
        write("test/a/ShapeTest.java", """
                package a;

                import org.junit.jupiter.api.Test;
                import org.junit.jupiter.api.condition.DisabledIf;
                import org.junit.jupiter.api.condition.EnabledIf;
                import org.junit.jupiter.params.provider.FieldSource;
                import org.junit.jupiter.params.provider.MethodSource;

                @EnabledIf("enabled")
                class ShapeTest {
                    static java.util.List<String> names = java.util.List.of();
                    static java.util.List<String> sameName = java.util.List.of();

                    static boolean enabled() {
                        return true;
                    }

                    static boolean disabled() {
                        return false;
                    }

                    static java.util.List<String> sides() {
                        return java.util.List.of();
                    }

                    static java.util.List<String> sides(int n) {
                        return java.util.List.of();
                    }

                    static java.util.List<String> own() {
                        return java.util.List.of();
                    }

                    @Test
                    void plain() {
                    }

                    @MethodSource({"sides()", "a.Factories#shared"})
                    @FieldSource("names")
                    @DisabledIf("disabled")
                    void param(String s) {
                    }

                    @MethodSource
                    @FieldSource
                    void own(String s) {
                    }

                    @FieldSource
                    void sameName(String s) {
                    }
                }
                """);
        write("test/a/OldTest.java", """
                package a;

                public class OldTest extends junit.framework.TestCase {
                    public void testSomething() {
                    }

                    public void helper() {
                    }
                }
                """);
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("test")), List.of())), null);
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        Map<String, List<Finding>> found = ws.engine.projectFindings(
                List.of("test/a/ShapeTest.java", "test/a/Factories.java", "test/a/OldTest.java"),
                Engine.Mode.CHECK
        );
        assertEquals(
                Map.of(
                        "test/a/Factories.java",
                        List.of("8:42 correctness/UnusedDeclaration Method 'unused()' is never used"),
                        "test/a/OldTest.java",
                        List.of("7:17 correctness/UnusedDeclaration Method 'helper()' is never used")
                ),
                found.entrySet().stream().collect(
                        Collectors.toMap(Map.Entry::getKey, e -> e.getValue().stream().map(Finding::brief).toList())
                )
        );
    }

    @Test
    void testsOfAModularProjectSeeItsMainSources() throws IOException {
        write(
                "jpm-format.jsonc",
                "{ \"linter\": { \"rules\": { \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }"
        );
        write(
                "src/module-info.java",
                "import java.lang.Deprecated;\n\n/* module not.this { */\n@Deprecated\n" + "module com.acme {\n}\n"
        );
        write("src/com/acme/Shape.java", """
                package com.acme;

                public class Shape {
                    public int sides() {
                        return 3;
                    }

                    public int unused() {
                        return 0;
                    }
                }
                """);
        write("test/com/acme/test/ShapeTest.java", """
                package com.acme.test;

                import com.acme.Shape;

                class ShapeTest {
                    int g() {
                        return new Shape().sides();
                    }
                }
                """);
        Project typed = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of())),
                null
        );
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        Map<String, List<Finding>> found =
                ws.engine.projectFindings(List.of("src/com/acme/Shape.java"), Engine.Mode.CHECK);
        assertEquals(
                List.of("8:16 correctness/UnusedDeclaration Method 'unused()' is never used"),
                found.get("src/com/acme/Shape.java").stream().map(Finding::brief).toList()
        );
    }

    @Test
    void builtInFormattersWithTheirOwnCheckAreListedForTheNativeImage() throws NoSuchMethodException {
        Set<Class<?>> own = new HashSet<>();
        for (Lint l : Registry.builtins().rules.all()) {
            if (l instanceof Formatter f
                    && f.getClass().getMethod("check", Context.class).getDeclaringClass() != Formatter.class) {
                own.add(f.getClass());
            }
        }
        assertEquals(own, Set.copyOf(Engine.OWN_CHECK));
    }

    @Test
    void qualifiedNamesAreCheckedWithGeneratedSourcesInModularProjects() throws IOException {
        write("src/module-info.java", "module com.acme {\n    exports com.acme;\n}\n");
        write("generated/com/acme/Gen.java", "package com.acme;\n\npublic class Gen {\n}\n");
        String code = "package com.acme;\n\npublic class Thing {\n    Gen gen;\n    java.util.List<String> names;\n}\n";
        write("src/com/acme/Thing.java", code);
        Project typed = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src"), dir.resolve("generated")), List.of())),
                null
        );
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        List<String> fs = ws.engine.run("src/com/acme/Thing.java", code, Engine.Mode.CHECK)
                .findings()
                .stream()
                .map(Finding::brief)
                .toList();
        assertTrue(fs.stream().anyMatch(f -> f.startsWith("5:5 ") && f.contains("QualifiedName")), fs.toString());
    }

    @Test
    void filesAttributedTogetherHaveTheFindingsOfFilesAttributedAlone() throws IOException {
        String base =
                "package com.acme;\n\npublic class Base {\n    protected boolean moody() {\n        return false;\n    "
                        + "}\n}\n";
        String cow = "package com.acme;\n\npublic class Cow extends Base {\n    protected boolean moody() {\n"
                + "        try {\n            return true;\n        } catch (IllegalStateException | "
                + "IllegalArgumentException e) {\n"
                + "            return false;\n        }\n    }\n}\n";
        write("src/com/acme/Base.java", base);
        write("src/com/acme/Cow.java", cow);
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        List<Map.Entry<String, String>> files =
                List.of(Map.entry("src/com/acme/Base.java", base), Map.entry("src/com/acme/Cow.java", cow));
        List<List<String>> alone = new ArrayList<>();
        for (Map.Entry<String, String> f : files) {
            alone.add(ws.engine.run(f.getKey(), f.getValue(), Engine.Mode.CHECK)
                    .findings()
                    .stream()
                    .map(Finding::brief)
                    .toList());
        }
        List<List<String>> together = ws.engine.runAll(files, Engine.Mode.CHECK)
                .stream()
                .map(r -> r.findings().stream().map(Finding::brief).toList())
                .toList();
        assertEquals(alone, together);
        assertEquals(
                List.of("4:23 style/MissingOverrideAnnotation Method 'moody' overrides a supertype method but has no"
                        + " @Override"),
                together.get(1)
        );
        assertEquals(
                2,
                typed.attributeAll(
                                Map.of(dir.resolve("src/com/acme/Base.java"), base,
                                        dir.resolve("src/com/acme/Cow.java"), cow)
                        )
                        .size()
        );
    }

    @Test
    void rulesThatCheckTheSameVersionOfAFileShareOneJavacTask() throws IOException {
        String code = "package com.acme;\n\nclass A {\n    java.util.List<String> names;\n}\n";
        write("src/com/acme/A.java", code);
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        FileContext.Javac javac = ws.engine.javac(new Source("src/com/acme/A.java", code), null);
        String shortened = code.replace("java.util.List", "List");
        Project.Checked first = javac.check(shortened);
        assertTrue(first.errors(), "List is not imported");
        assertSame(first, javac.check(shortened));
        Project.Checked other = javac.check(code);
        assertNotSame(first, other);
        assertFalse(other.errors());
        for (int i = 0; i < Engine.CHECKS_KEPT; i++) javac.check(code + "\n".repeat(i + 1));
        assertNotSame(first, javac.check(shortened), "only the last versions are kept");
        assertNotSame(
                first,
                ws.engine.javac(new Source("src/com/acme/A.java", code), null).check(shortened),
                "each file has its own"
        );
    }

    @Test
    void aFileWithErrorsIsNotCheckedAgain() throws IOException {
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Workspace ws = Workspace.open(dir, typed, false, w -> {
        });
        String code = "package com.acme;\n\nimport missing.Dep;\n\nclass A {\n}\n";
        Path file = write("src/com/acme/A.java", code);
        Source source = new Source("src/com/acme/A.java", code);
        TypeInfo types = typed.attribute(file, code);
        assertTrue(typed.hasErrors(types));
        assertNull(ws.engine.javac(source, () -> types).check(code + "\n"));
        FileContext.Javac unknown = ws.engine.javac(source, null);
        assertTrue(unknown.check(code + "\n").errors());
        assertTrue(unknown.check(code + "\n\n").errors());
        assertNull(unknown.check(code + "\n\n\n"), "the file itself has errors");
    }

    @Test
    void errorsAreKnownForEveryFileOfABatch() throws IOException {
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        Map<Path, String> texts = new HashMap<>();
        for (int i = 0; i < 150; i++) {
            String code = "package com.acme;\n\nimport missing.Dep;\n\nclass A" + i + " {\n}\n";
            texts.put(write("src/com/acme/A" + i + ".java", code), code);
        }
        assertEquals(texts.keySet(), typed.attributeWithErrors(texts).errors());
        assertTrue(typed.attributeAll(texts).values().stream().allMatch(typed::hasErrors));
    }

    @Test
    void classFilesJavacCannotReadAreReportedOnce() throws IOException {
        Path lib = dir.resolve("lib");
        Path libSrc = write(
                "libsrc/com/lib/Base.java",
                "package com.lib;\n\npublic class Base {\n    public void f() {\n    }\n}\n"
        );
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler()
                .run(null, null, null, "-d", lib.toString(), libSrc.toString());
        assertEquals(0, rc);
        Path cls = lib.resolve("com/lib/Base.class");
        byte[] bytes = Files.readAllBytes(cls);
        bytes[6] = 0;
        bytes[7] = 99;
        Files.write(cls, bytes);
        String code = "package com.acme;\n\npublic class A extends com.lib.Base {\n    public void f() {\n    }\n}\n";
        write("src/com/acme/A.java", code);
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of(lib))), null);
        List<String> warnings = new ArrayList<>();
        Workspace ws = Workspace.open(dir, typed, false, warnings::add);
        ws.engine.run("src/com/acme/A.java", code, Engine.Mode.CHECK);
        ws.engine.run("src/com/acme/A.java", code, Engine.Mode.CHECK);
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(
                warnings.getFirst().contains("could not read the classpath, so type-aware rules may miss findings"),
                warnings.getFirst()
        );
        assertTrue(warnings.getFirst().contains("class file has wrong version 99.0"), warnings.getFirst());
    }

    @Test
    void aModuleDeclarationOutsideAModularSourceFolderIsAttributedWithoutAWarning() throws IOException {
        write("src/com/acme/A.java", "package com.acme;\n\nclass A {\n}\n");
        Project typed =
                new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        List<String> warnings = new ArrayList<>();
        Workspace ws = Workspace.open(dir, typed, false, warnings::add);
        ws.engine.run("X.java", "module com.acme {\n}\n", Engine.Mode.CHECK);
        assertEquals(List.of(), warnings);
    }

    @Test
    void theCacheKeyIncludesJpmFormatsOwnCode() {
        String code = Workspace.codeFingerprint();
        assertEquals(64, code.length(), "a SHA-256 of the classes this test runs");
        assertEquals(code, Workspace.codeFingerprint());
    }

    @Test
    void theFormatterSupportsThisJdk() {
        assertTrue(Jdks.formatterSupported(), Jdks.unsupportedMessage());
    }

    @Test
    void syntaxErrorsAreReported() {
        List<String> fs = RuleTester.of(new JavaFormat()).findings("class A { void f( }");
        assertEquals(1, fs.size());
        assertTrue(fs.getFirst().contains("syntax/ParseError"), fs.toString());
    }

    @Test
    void formatterOffRegionsAreKept() {
        RuleTester t = RuleTester.of(new JavaFormat());
        String in = """
                class A {
                    // @formatter:off
                    int[] m = { 1,0,
                                0,1 };
                    // @formatter:on
                    int   x;
                    // jpm-ignore format
                    void   keep( ) { }
                    void   fix( ) { }
                }
                """;
        String out = t.format(in);
        assertTrue(out.contains("    int[] m = { 1,0,\n                0,1 };\n"), out);
        assertTrue(out.contains("    int x;"), out);
        assertTrue(out.contains("    void   keep( ) { }"), out);
        assertTrue(out.contains("    void fix() {}"), out);
        assertEquals(List.of(), t.findings(out));
    }

    @Test
    void suppressionComments() {
        RuleTester t = RuleTester.of(new UnusedLocalVariable(), new PointlessBooleanExpression());
        String in = """
                class A {
                    void f() {
                        // jpm-ignore lint/correctness/UnusedLocalVariable: needed for the debugger
                        int a = 1;
                        int b = 2;
                        // jpm-ignore-start lint/correctness: generated
                        int c = 3;
                        int d = 4;
                        // jpm-ignore-end lint/correctness
                        // jpm-ignore lint/correctness/UnusedLocalVariable
                        int e = 5;
                        // jpm-ignore lint/complexity: nothing to suppress
                        int g = 6;
                        // jpm-ignore lint/nope/Rule: bad
                    }
                    @SuppressWarnings("unused") void h() { int i = 1; }
                    @SuppressWarnings({"UnusedLocalVariable"}) void j() { int k = 1; }
                    void l() {
                        //noinspection UnusedLocalVariable
                        int m = 1;
                    }
                }
                """;
        assertEquals(
                List.of(
                        "5:13 correctness/UnusedLocalVariable Local variable 'b' is never used",
                        "10:9 suppressions/InvalidSuppression Suppression needs a reason: // jpm-ignore "
                                + "lint/correctness/UnusedLocalVariable: <reason>",
                        "11:13 correctness/UnusedLocalVariable Local variable 'e' is never used",
                        "12:9 suppressions/UnusedSuppression Unused suppression: nothing matches lint/complexity here",
                        "13:13 correctness/UnusedLocalVariable Local variable 'g' is never used",
                        "14:9 suppressions/InvalidSuppression Unknown category \"nope\"; categories are [complexity, "
                                + "correctness, custom, internal, suppressions, syntax]"
                ),
                t.findings(in)
        );
    }

    @Test
    void wholeFileSuppression() {
        RuleTester t = RuleTester.of(new UnusedLocalVariable(), new PointlessBooleanExpression());
        assertEquals(
                List.of("2:41 complexity/PointlessBooleanExpression 'b == true' can be simplified to 'b'"),
                t.findings("// jpm-ignore-all lint/correctness/UnusedLocalVariable: legacy code\n"
                        + "class A { boolean b; void f() { int x = b == true ? 1 : 0; } }")
        );
    }

    @Test
    void suppressionOutlivesReformatting() {
        RuleTester t = RuleTester.withBuiltins();
        String in =
                "class A {\n    // jpm-ignore lint/correctness/UnusedLocalVariable: demo\n    void f() { int x = 1; "
                        + "}\n}\n";
        String out = t.format(in);
        assertEquals(
                "class A {\n    // jpm-ignore lint/correctness/UnusedLocalVariable: demo\n    void f() {\n        int "
                        + "x = 1;\n    }\n}\n",
                out
        );
        assertEquals(List.of(), t.findings(out));
    }

    @Test
    void configWithExtendsOverridesAndIgnore() throws IOException {
        write("shared/format.jsonc", """
                { "linter": { "rules": { "suspicious": { "EmptyCatchBlock": "error" } } } }
                """);
        write("project.jsonc", """
                { "name": "demo", "extensions": { "format": { "ignore": ["src/**"] } } }
                """);
        write("jpm-format.jsonc", """
                {
                  // comments and trailing commas are fine
                  "extends": ["shared/format.jsonc"],
                  "ignore": ["src/gen/**"],
                  "overrides": [ { "include": ["test/**"], "linter": { "rules": { "suspicious": { "EmptyCatchBlock": "off" } } } } ],
                }
                """);
        String code = "class A { void f() { try {} catch (Exception e) {} } }\n";
        write("src/A.java", code);
        write("test/A.java", code);
        write("src/gen/G.java", code);
        Workspace ws = open();
        assertEquals(
                List.of(dir.resolve("src/A.java"), dir.resolve("test/A.java")),
                ws.files(List.of()).stream().filter(p -> p.toString().endsWith(".java")).toList()
        );
        Lint ecb = ws.registry.rules.get("EmptyCatchBlock");
        assertEquals(Severity.ERROR, ws.config.settings("src/A.java").level(ecb, true));
        assertEquals(Severity.OFF, ws.config.settings("test/A.java").level(ecb, true));
        assertTrue(ws.config.ignored("src/gen/G.java"));
        assertTrue(ws.config.ignored("dist/x.java"));
        assertFalse(ws.config.ignored("src/A.java"), "project.jsonc configures no formatter");
    }

    @Test
    void configFilesInFoldersApplyBelowThem() throws IOException {
        write("jpm-format.jsonc", "{ \"linter\": { \"recommended\": false } }");
        write("project.jsonc", "{ \"name\": \"root\", \"workspace\": [\"lib\"] }");
        write("lib/project.jsonc", "{ \"name\": \"lib\" }");
        write("lib/jpm-format.jsonc", "{ \"linter\": { \"recommended\": true } }");
        Workspace ws = open();
        Lint ecb = ws.registry.rules.get("EmptyCatchBlock");
        assertEquals(Severity.OFF, ws.config.settings("src/A.java").level(ecb, true));
        assertEquals(Severity.WARN, ws.config.settings("lib/src/A.java").level(ecb, true));
        assertEquals(Severity.ERROR, ws.config.settings("src/A.java").level(ws.registry.rules.get("JavaFormat"), true));
    }

    @Test
    void aFormatterThatFailsIsReportedInCheckMode() {
        Formatter broken = new Formatter() {
            @Override
            public String id() {
                return "Broken";
            }

            @Override
            public String format(Context ctx) {
                throw new IllegalStateException("no jars");
            }
        };
        List<String> found = RuleTester.of(broken).findings("class A {}\n");
        assertEquals(1, found.size(), found.toString());
        assertTrue(
                found.getFirst().contains("internal/RuleCrash Broken failed: java.lang.IllegalStateException: no jars"),
                found.getFirst()
        );
    }

    @Test
    void formattersByName() throws IOException {
        Path root = Path.of("/p");
        assertNull(ExternalFormatter.parse("jpm", root, null));
        assertEquals("2.103.0", ExternalFormatter.parse("palantir", root, null).version());
        assertEquals(
                new ExternalFormatter.Spec(
                        "palantir",
                        "com.palantir.javaformat:palantir-java-format",
                        "2.50.0",
                        root,
                        null
                ),
                ExternalFormatter.parse("palantir@2.50.0", root, null)
        );
        assertEquals(
                new ExternalFormatter.Spec(
                        "google-java-format",
                        "com.google.googlejavaformat:google-java-format",
                        "latest",
                        root,
                        null
                ),
                ExternalFormatter.parse("google-java-format", root, null)
        );
        assertEquals("^1.24", ExternalFormatter.parse("google-java-format@^1.24", root, null).version());
        assertTrue(
                assertThrows(FormatException.class, () -> ExternalFormatter.parse("eclipse-x", root, null))
                        .getMessage()
                        .contains("\"google-java-format[@<version>]\"")
        );
        assertThrows(FormatException.class, () -> ExternalFormatter.parse("palantir@", root, null));
        assertEquals("4.32", ExternalFormatter.parse("eclipse@4.32", root, root.resolve("e.xml")).version());
        assertThrows(FormatException.class, () -> ExternalFormatter.parse("jpm", root, root.resolve("e.xml")));
        assertThrows(
                FormatException.class,
                () -> ExternalFormatter.parse("google-java-format", root, root.resolve("e.xml"))
        );
        write("jpm-format.jsonc", "{ \"java\": { \"style\": \"google-java-format@1.24.0\" } }");
        Config.Settings s = open().config.settings("A.java");
        assertEquals("1.24.0", s.externalFormatter().version());
        assertFalse(s.ownStyle());
    }

    @Test
    void formattersFromAUrlOrGit() throws IOException {
        Path root = Path.of("/p");
        assertEquals(
                new ExternalFormatter.Spec("git", "github:me/fmt", "*", root, null),
                ExternalFormatter.parse("github:me/fmt", root, null)
        );
        assertEquals("^1.2", ExternalFormatter.parse("github:me/fmt@^1.2", root, null).version());
        assertEquals("#main", ExternalFormatter.parse("codeberg:me/fmt#main", root, null).version());
        assertEquals("github:me/repo/fmt", ExternalFormatter.parse("github:me/repo/fmt#main", root, null).key());
        ExternalFormatter.Spec jar =
                ExternalFormatter.parse("https://example.com/f.jar#sha256=" + "a".repeat(64), root, null);
        assertEquals(new ExternalFormatter.Spec("jar", "https://example.com/f.jar", "a".repeat(64), root, null), jar);
        assertNull(ExternalFormatter.parse("https://example.com/f.jar", root, null).version());
        assertThrows(FormatException.class, () -> ExternalFormatter.parse("https://example.com/f.zip", root, null));
        assertThrows(
                FormatException.class,
                () -> ExternalFormatter.parse("https://example.com/f.jar#sha256=xyz", root, null)
        );
        assertThrows(FormatException.class, () -> ExternalFormatter.parse("github:me/fmt@", root, null));
        assertThrows(
                FormatException.class,
                () -> ExternalFormatter.parse("github:me/fmt", root, root.resolve("e.xml"))
        );
    }

    @Test
    void aJarWithARuleSetFormats() throws Exception {
        Path src = write("fmt/up/Upper.java", """
                package up;

                import dev.jpm.format.api.Context;
                import dev.jpm.format.api.Formatter;
                import dev.jpm.format.api.RuleSet;
                import dev.jpm.format.api.Rules;

                public class Upper implements RuleSet, Formatter {
                    public void register(Rules rules) { rules.add(this); }
                    public String id() { return "Upper"; }
                    public String format(Context ctx) { return ctx.source().replace("class a", "class A"); }
                }
                """);
        Path classes = dir.resolve("fmt/classes");
        int code = javax.tools.ToolProvider.getSystemJavaCompiler().run(
                null,
                null,
                null,
                "-d",
                classes.toString(),
                "-cp",
                System.getProperty("java.class.path"),
                src.toString()
        );
        assertEquals(0, code);
        Path jarFile = dir.resolve("fmt/upper.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(jarFile))) {
            out.putNextEntry(new java.util.jar.JarEntry("up/Upper.class"));
            out.write(Files.readAllBytes(classes.resolve("up/Upper.class")));
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/dev.jpm.format.api.RuleSet"));
            out.write("up.Upper\n".getBytes(StandardCharsets.UTF_8));
        }
        String sha = Hashing.sha256(Files.readAllBytes(jarFile));
        write("jpm-format.jsonc", "{ \"java\": { \"style\": \"" + jarFile.toUri() + "#sha256=" + sha + "\" } }");
        Config.Settings s = open().config.settings("A.java");
        assertFalse(s.ownStyle());
        FileContext ctx =
                new FileContext(new Source("A.java", "class a {}\n"), null, Severity.ERROR, s, null, new ArrayList<>());
        assertEquals("class A {}\n", ExternalFormatter.format(s.externalFormatter(), ctx));
        assertTrue(Files.isDirectory(dir.resolve(".cache/format/formatters")), "the jar is kept in the cache");
        write(
                "jpm-format.jsonc",
                "{ \"java\": { \"style\": \"" + jarFile.toUri() + "#sha256=" + "0".repeat(64) + "\" } }"
        );
        Config.Settings wrong = open().config.settings("A.java");
        FormatException e =
                assertThrows(FormatException.class, () -> ExternalFormatter.format(wrong.externalFormatter(), ctx));
        assertTrue(e.getMessage().contains("has SHA-256 " + sha), e.getMessage());
    }

    @Test
    void spotlessStepsFormatTheFilesTheyInclude() throws IOException {
        List<String> made = new ArrayList<>();
        var before = SpotlessSteps.factory;
        SpotlessSteps.factory = (root, step) -> {
            made.add(step.name() + (step.version() == null ? "" : "@" + step.version()) + step.options());
            return switch (step.name()) {
                case "trimTrailingWhitespace" -> (text, file) -> text.replaceAll("[ \t]+\n", "\n");
                case "endWithNewline" -> (text, file) -> text.endsWith("\n") ? text : text + "\n";
                default -> (text, file) -> text.toUpperCase(java.util.Locale.ROOT);
            };
        };
        try {
            write(
                    "jpm-format.jsonc",
                    "{ \"files\": ["
                            + " { \"include\": [\"**/*.kt\"], \"steps\": [\"ktfmt@0.53\", \"trimTrailingWhitespace\"] "
                            + "},"
                            + " { \"include\": [\"**/*.kt\", \"**/*.md\"], \"steps\": [\"endWithNewline\"] } ] }"
            );
            write("src/app/Main.kt", "fun main() {}  \r\nval x = 1");
            write("README.md", "# hi  \n");
            write("notes.txt", "left alone");
            Workspace ws = open();
            assertEquals(
                    List.of("README.md", "src/app/Main.kt"),
                    ws.files(List.of())
                            .stream()
                            .map(p -> Config.rel(dir, p))
                            .filter(r -> !r.endsWith(".java") && !r.equals(Config.FILE))
                            .toList()
            );
            Engine.Result check = ws.engine.run("src/app/Main.kt", "fun main() {}  \r\nval x = 1", Engine.Mode.CHECK);
            assertEquals(1, check.findings().size(), check.findings().toString());
            assertEquals(
                    "Not formatted by ktfmt, trimTrailingWhitespace, endWithNewline",
                    check.findings().getFirst().message()
            );
            assertEquals(2, check.findings().getFirst().endLine());
            assertFalse(check.changed());
            Engine.Result fmt = ws.engine.run("src/app/Main.kt", "fun main() {}  \r\nval x = 1", Engine.Mode.FORMAT);
            assertEquals(
                    "FUN MAIN() {}\r\nVAL X = 1\r\n",
                    fmt.output(), "steps see \\n and the file keeps its line endings"
            );
            assertEquals(List.of(), ws.engine.run("README.md", "# hi\n", Engine.Mode.CHECK).findings());
            assertEquals(List.of("ktfmt@0.53{}", "trimTrailingWhitespace{}", "endWithNewline{}"), made);
        } finally {
            SpotlessSteps.factory = before;
        }
    }

    @Test
    void aStepThatFailsOnAFileReportsFindingsAndTheRunGoesOn() throws IOException {
        var before = SpotlessSteps.factory;
        SpotlessSteps.factory = (root, step) -> (text, file) -> {
            if (text.contains("bad")) {
                throw new IllegalStateException(new RuntimeException(
                        "L1: (standard:filename) File name should be PascalCase\nL2:5: (standard:no-wildcard-imports) "
                                + "Wildcard import"
                ));
            }
            if (text.contains("odd")) throw new IllegalStateException("cannot cope");
            return text;
        };
        try {
            write("jpm-format.jsonc", "{ \"files\": [ { \"include\": [\"**/*.kt\"], \"steps\": [\"ktlint\"] } ] }");
            Workspace ws = open();
            Engine.Result bad = ws.engine.run("a.kt", "val bad = 1\nimport x.*\n", Engine.Mode.FORMAT);
            assertEquals(
                    List.of(
                            "1:1 style/SpotlessSteps ktlint: (standard:filename) File name should be PascalCase",
                            "2:5 style/SpotlessSteps ktlint: (standard:no-wildcard-imports) Wildcard import"
                    ),
                    bad.findings().stream().map(Finding::brief).toList()
            );
            assertFalse(bad.changed());
            assertTrue(bad.partial(), "not cached");
            assertEquals(
                    List.of("1:1 style/SpotlessSteps the ktlint step failed: cannot cope"),
                    ws.engine.run("b.kt", "odd\n", Engine.Mode.CHECK)
                            .findings()
                            .stream()
                            .map(Finding::brief)
                            .toList()
            );
            assertEquals(List.of(), ws.engine.run("c.kt", "fine\n", Engine.Mode.CHECK).findings());
        } finally {
            SpotlessSteps.factory = before;
        }
    }

    @Test
    void aFileThatIsNotUtf8IsAFindingAndTheOthersAreStillChecked() throws IOException {
        Files.write(dir.resolve("bad.properties"), new byte[]{'a', '=', 'c', 'a', 'f', (byte) 0xe9, '\n'});
        write("good.properties", "b = 1\n");
        Workspace ws = open();
        Map<Path, Engine.Result> out = Main.process(
                ws,
                null,
                List.of(dir.resolve("bad.properties"), dir.resolve("good.properties")),
                Engine.Mode.CHECK
        );
        assertEquals(
                List.of("1:1 syntax/ParseError The file is not UTF-8, which is the only encoding jpm-format reads"),
                out.get(dir.resolve("bad.properties")).findings().stream().map(Finding::brief).toList()
        );
        assertEquals(
                List.of("Not formatted by properties"),
                out.get(dir.resolve("good.properties"))
                        .findings()
                        .stream()
                        .map(Finding::message)
                        .toList()
        );
    }

    @Test
    void propertiesJsonAndXmlAreFormattedByDefault() throws IOException {
        write("jpm-format.jsonc", "{ \"files\": [" + " { \"include\": [\"legacy/**\"], \"steps\": [] } ] }");
        write("src/app.properties", "a = 1\n");
        write("data.json", "{\"a\":1}\n");
        write("pom.xml", "<project>\n<a/>\n</project>\n");
        write("legacy/old.xml", "<x>\n<y/>\n</x>\n");
        write("notes.txt", "left alone");
        Workspace ws = open();
        assertEquals(
                List.of("data.json", "jpm-format.jsonc", "pom.xml", "src/app.properties"),
                ws.files(List.of())
                        .stream()
                        .map(p -> Config.rel(dir, p))
                        .filter(r -> !r.endsWith(".java"))
                        .toList()
        );
        assertEquals("a=1\n", ws.engine.run("src/app.properties", "a = 1\n", Engine.Mode.FORMAT).output());
        assertEquals("{ \"a\": 1 }\n", ws.engine.run("data.json", "{\"a\":1}\n", Engine.Mode.FORMAT).output());
        assertEquals(
                "<project>\r\n    <a/>\r\n</project>\r\n",
                ws.engine.run("pom.xml", "<project>\r\n<a/>\r\n</project>\r\n", Engine.Mode.FORMAT).output()
        );
        Engine.Result check = ws.engine.run("pom.xml", "<project>\n<a/>\n</project>\n", Engine.Mode.CHECK);
        assertEquals("Not formatted by xml", check.findings().getFirst().message());
        assertEquals(
                List.of("oxfmt"),
                SpotlessSteps.stepsFor(List.of(), "README.md")
                        .stream()
                        .map(SpotlessSteps.Step::name)
                        .toList()
        );
        assertEquals(
                List.of("gherkinUtils"),
                SpotlessSteps.stepsFor(List.of(), "a.feature")
                        .stream()
                        .map(SpotlessSteps.Step::name)
                        .toList()
        );
        assertEquals(List.of(), SpotlessSteps.stepsFor(List.of(), "build.gradle"));
    }

    @Test
    void theDefaultSectionAppliesToEveryTypeThatDoesNotSetItsOwn() throws IOException {
        write("project.jsonc", "{}");
        Workspace plain = open();
        assertEquals(
                "{\n  \"a\": [\n    1\n  ]\n}\n",
                plain.engine.run("d.json", "{\n\"a\": [\n1]\n}\n", Engine.Mode.FORMAT).output(),
                "no default section: each type its own default"
        );
        assertEquals(
                Map.of(),
                SpotlessSteps.oxfmtOptions(plain.config.steps("c.yml").getFirst()),
                "no default section: YAML is oxfmt's default"
        );
        write(
                "jpm-format.jsonc",
                "{ \"default\": { \"indentWidth\": 3 },"
                        + " \"java\": { \"indentWidth\": 2 }, \"json\": { \"style\": \"pretty\" } }"
        );
        Workspace ws = open();
        assertEquals(
                "class A {\n  int x;\n}\n",
                ws.engine.run("A.java", "class A {int x;}\n", Engine.Mode.FORMAT).output()
        );
        assertEquals(
                "{\n   \"a\": 1\n}\n",
                ws.engine.run("d.json", "{\"a\": 1}\n", Engine.Mode.FORMAT).output(),
                "the default's indentWidth, the json section's style"
        );
        assertEquals("<a>\n   <b/>\n</a>\n", ws.engine.run("x.xml", "<a>\n<b/>\n</a>\n", Engine.Mode.FORMAT).output());
        assertEquals(
                Map.of("tabWidth", 3),
                SpotlessSteps.oxfmtOptions(ws.config.steps("c.yml").getFirst()),
                "the default's indentWidth, as oxfmt's tabWidth"
        );
        write("jpm-format.jsonc", "{ \"json\": { \"tabs\": 1 } }");
        assertTrue(assertThrows(FormatException.class, this::open).getMessage().contains("unknown key \"tabs\""));
        write("jpm-format.jsonc", "{ \"formatter\": { \"indentWidth\": 2 } }");
        assertTrue(assertThrows(FormatException.class, this::open).getMessage().contains("go in \"java\""));
        write("jpm-format.jsonc", "{ \"default\": { \"style\": \"pretty\" } }");
        assertTrue(assertThrows(FormatException.class, this::open).getMessage().contains("unknown key \"style\""));
    }

    @Test
    void trailingCommasWarnInJsoncAndAreErrorsInJsonAndFormattingRemovesThem() throws IOException {
        write("project.jsonc", "{}");
        Workspace ws = open();
        String jsonc = "{\n  \"a\": [1, 2,],\n  \"b\": 1, // last\n}\n";
        List<Finding> check = ws.engine.run("c.jsonc", jsonc, Engine.Mode.CHECK)
                .findings()
                .stream()
                .filter(f -> f.rule().equals("TrailingComma"))
                .toList();
        assertEquals(
                List.of("2:13 style/TrailingComma Trailing comma", "3:9 style/TrailingComma Trailing comma"),
                check.stream().map(Finding::brief).toList()
        );
        assertEquals(List.of(Severity.WARN, Severity.WARN), check.stream().map(Finding::severity).toList());
        assertEquals(
                "{\n  \"a\": [1, 2],\n  \"b\": 1 // last\n}\n",
                Fix.apply(jsonc, check.stream().flatMap(f -> f.fix().edits().stream()).toList())
        );
        Engine.Result formatted = ws.engine.run("c.jsonc", jsonc, Engine.Mode.FORMAT);
        assertEquals("{\n  \"a\": [1, 2],\n  \"b\": 1 // last\n}\n", formatted.output(), "fixed by default");
        assertEquals(List.of(), formatted.findings());
        Engine.Result json = ws.engine.run("d.json", "{ \"a\": 1, }\n", Engine.Mode.CHECK);
        assertEquals(
                List.of("1:9 style/TrailingComma Trailing comma: JSON does not allow one"),
                json.findings().stream().map(Finding::brief).toList()
        );
        assertEquals(Severity.ERROR, json.findings().getFirst().severity());
        assertEquals("{ \"a\": 1 }\n", ws.engine.run("d.json", "{ \"a\": 1, }\n", Engine.Mode.FORMAT).output());
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"TrailingComma\": \"warn\" } } } }");
        assertEquals(
                Severity.ERROR,
                open().engine.run("d.json", "[1,]\n", Engine.Mode.CHECK).findings().getFirst().severity(),
                "a level other than off does not make it legal JSON"
        );
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"TrailingComma\": \"off\" } } } }");
        Workspace off = open();
        assertEquals(List.of(), off.engine.run("d.json", "[1,]\n", Engine.Mode.CHECK).findings());
        assertEquals("[1,]\n", off.engine.run("d.json", "[1,]\n", Engine.Mode.FORMAT).output(), "off keeps them");
    }

    @Test
    void unnecessarySemicolonsAreRemovedUnlessTheRuleIsOff() throws IOException {
        write("project.jsonc", "{}");
        String in = """
                import java.util.List;;

                class A {
                    int x;;

                    void f(List<String> l) {
                        ;
                        for (;;) ;
                    };

                    ;

                    // kept
                    ;
                    enum E {
                        X, Y;

                        int y;
                    };
                };
                """;
        String out = """
                import java.util.List;

                class A {
                    int x;

                    void f(List<String> l) {
                        for (; ; ) ;
                    }

                    // kept
                    enum E {
                        X, Y;

                        int y;
                    }
                }
                """;
        Workspace ws = open();
        assertEquals(out, ws.engine.run("A.java", in, Engine.Mode.FORMAT).output());
        assertEquals(out, ws.engine.run("A.java", out, Engine.Mode.FORMAT).output());
        write(
                "jpm-format.jsonc",
                "{ \"linter\": { \"rules\": { \"complexity\": { \"UnnecessarySemicolon\": \"off\" } } } }"
        );
        assertTrue(
                open().engine.run("A.java", in, Engine.Mode.FORMAT).output().contains("int x;\n    ;\n"),
                "off keeps them"
        );
    }

    @Test
    void duplicateKeysAndCommentsInJsonAreFoundInFilesThatAreNotJavaAndJpmIgnoreSuppressesThem() throws IOException {
        write("project.jsonc", "{}");
        Workspace ws = open();
        assertEquals(
                List.of("2:3 correctness/DuplicateKey Duplicate key 'a'"),
                ws.engine.run("c.json", "{ \"a\": 1,\n  \"a\": 2 }\n", Engine.Mode.CHECK)
                        .findings()
                        .stream()
                        .filter(f -> !f.rule().equals("SpotlessSteps"))
                        .map(Finding::brief)
                        .toList()
        );
        List<Finding> comment = ws.engine.lintFile("c.json", "{\n  // note\n  \"a\": 1\n}\n");
        assertEquals(
                List.of("2:3 correctness/JsonComment Comment: JSON does not allow one"),
                comment.stream().map(Finding::brief).toList()
        );
        assertEquals(Severity.ERROR, comment.getFirst().severity());
        assertEquals(
                List.of(),
                ws.engine.lintFile("tsconfig.json", "{\n  // note\n  \"a\": 1\n}\n"),
                "JSONC by convention"
        );
        List<Finding> props = ws.engine.run("a.properties", "a=1\nb=2\na=3\n", Engine.Mode.CHECK)
                .findings()
                .stream()
                .filter(f -> !f.rule().equals("SpotlessSteps"))
                .toList();
        assertEquals(
                List.of("3:1 correctness/DuplicateKey Duplicate key 'a'"),
                props.stream().map(Finding::brief).toList()
        );
        assertEquals(Severity.WARN, props.getFirst().severity());
        assertEquals(
                List.of("4:1 correctness/DuplicateKey Duplicate key 'a'"),
                ws.engine.lintFile("c.yml", "a: 1\nb:\n  a: 2\na: 3\n")
                        .stream()
                        .map(Finding::brief)
                        .toList()
        );
        assertEquals(
                List.of(),
                ws.engine.lintFile(
                        "c.yml",
                        "a: 1\n# jpm-ignore lint/correctness/DuplicateKey: read by a tool that wants it\na: 3\n"
                )
        );
        assertEquals(
                List.of("2:1 suppressions/UnusedSuppression"),
                ws.engine.lintFile("c.yml", "a: 1\n# jpm-ignore lint/correctness/DuplicateKey: no\nb: 3\n")
                        .stream()
                        .map(f -> f.brief().substring(0, f.brief().indexOf(' ', f.brief().indexOf(' ') + 1)))
                        .toList()
        );
        List<Finding> toml = ws.engine.lintFile("c.toml", "[t]\na = 1\na = 2\n");
        assertEquals(
                List.of("3:1 correctness/DuplicateKey Duplicate key 'a'"),
                toml.stream().map(Finding::brief).toList()
        );
        assertEquals(Severity.ERROR, toml.getFirst().severity(), "TOML forbids it");
    }

    @Test
    void allRunsEveryLintInCheckAndAppliesTheFixesOfThoseThatAreOnInFormat() throws IOException {
        write("project.jsonc", "{}");
        Workspace ws = open();
        String code = "/**\n * See https://example.com.\n */\nclass A {\n    void f(int p) {\n    }\n}\n";
        List<String> plain = ws.engine.run("A.java", code, Engine.Mode.CHECK)
                .findings()
                .stream()
                .map(Finding::rule)
                .toList();
        assertEquals(List.of("BareJavadocUrl"), plain);
        assertEquals(code, ws.engine.run("A.java", code, Engine.Mode.FORMAT).output(), "the fix is offered only");
        ws.engine.all = true;
        List<Finding> every = ws.engine.run("A.java", code, Engine.Mode.CHECK).findings();
        assertEquals(
                List.of("BareJavadocUrl", "MissingSinceTag", "LocalCanBeFinal"),
                every.stream().map(Finding::rule).toList()
        );
        assertEquals(Severity.WARN, every.get(1).severity(), "an off rule reports at a warning");
        String formatted = ws.engine.run("A.java", code, Engine.Mode.FORMAT).output();
        assertTrue(formatted.contains("<a href=\"https://example.com\">https://example.com</a>"), formatted);
        assertTrue(formatted.contains("void f(int p)"), "an off rule's fix is not applied");
        assertTrue(Main.parse(List.of("--all")).all());
    }

    @Test
    void onlyOtherStylesNeedJavacsInternals() throws IOException {
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": {} } } }");
        assertFalse(Config.otherStyle(dir));
        write(
                "sub/jpm-format.jsonc",
                "{ \"overrides\": [ { \"include\": [\"**\"]," + " \"java\": { \"style\": \"palantir\" } } ] }"
        );
        assertTrue(Config.otherStyle(dir));
    }

    @Test
    void spotlessStepErrors() {
        assertEquals(
                new SpotlessSteps.Step("jsonSimple", null, Map.of("indent", 2L)),
                SpotlessSteps.parse(List.of(Map.of(
                                "include",
                                List.of("*.json"),
                                "steps",
                                List.of(Map.of("step", "jsonSimple", "indent", 2L))
                        )))
                        .getFirst()
                        .steps()
                        .getFirst()
        );
        for (Object bad : List.of(
                List.of(Map.of("include", List.of("*.kt"), "steps", List.of("ktfmtt"))),
                List.of(Map.of("include", List.of("*.kt"), "steps", List.of("trimTrailingWhitespace@1"))),
                List.of(Map.of("include", List.of("*.kt"), "steps", List.of("ktfmt@"))),
                List.of(Map.of("include", List.of("*.kt"), "steps", List.of(Map.of("step", "ktfmt", "indent", 2L)))),
                List.of(Map.of("include", List.of(), "steps", List.of("ktfmt"))),
                List.of(Map.of("include", List.of("*.kt"), "steps", List.of("ktfmt"), "exclude", List.of())),
                Map.of()
        )) {
            assertThrows(FormatException.class, () -> SpotlessSteps.parse(bad), bad.toString());
        }
        assertEquals(
                List.of(),
                SpotlessSteps.stepsFor(
                        SpotlessSteps.parse(List.of(Map.of("include", List.of("**"), "steps", List.of("ktfmt")))),
                        "A.java"
                ),
                "Java files are the engine's"
        );
    }

    @Test
    void configErrors() throws IOException {
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"NoSuchRule\": \"warn\" } } } }");
        assertTrue(assertThrows(FormatException.class, this::open).getMessage().contains("no rule named NoSuchRule"));
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"style\": { \"EmptyCatchBlock\": \"warn\" } } } }");
        assertTrue(
                assertThrows(FormatException.class, this::open).getMessage().contains("is in category \"suspicious\"")
        );
        write("jpm-format.jsonc", "{ \"java\": { \"tabs\": true } }");
        assertTrue(assertThrows(FormatException.class, this::open).getMessage().contains("unknown key \"tabs\""));
        write("jpm-format.jsonc", "{ \"java\": { \"lineWidth\": 5 } }");
        Workspace ws = open();
        assertTrue(assertThrows(FormatException.class, () -> ws.config.settings("A.java"))
                .getMessage()
                .contains("java.lineWidth must be from 20 to 1000, not 5"));
    }

    @Test
    void ruleOptionsReachTheRule() {
        Lint withOptions = new Lint() {
            @Override
            public String id() {
                return "Opts";
            }

            @Override
            public void check(Context ctx) {
                ctx.report(0, 1, "max=" + ctx.options().get("max"), null);
            }
        };
        RuleTester t = RuleTester.of(withOptions)
                .config(
                        "{ \"linter\": { \"rules\": { \"custom\": { \"Opts\": { \"level\": \"error\", \"options\": { "
                                + "\"max\": "
                                + "3 } } } } } }"
                );
        List<Finding> fs = t.check("class A {}");
        assertEquals("max=3", fs.getFirst().message());
        assertEquals(Severity.ERROR, fs.getFirst().severity());
    }

    @Test
    void customRulesFromTheRulesFolder() throws IOException {
        write("jpm-format.jsonc", "{ \"linter\": { \"rules\": { \"custom\": { \"NoPrintln\": \"error\" } } } }");
        write("rules/NoPrintln.java", """
                import com.sun.source.tree.MemberSelectTree;
                import com.sun.source.util.TreeScanner;
                import dev.jpm.format.api.*;

                public class NoPrintln implements Lint {
                    public String id() { return "NoPrintln"; }
                    public void check(Context ctx) {
                        new TreeScanner<Void, Void>() {
                            @Override public Void visitMemberSelect(MemberSelectTree t, Void v) {
                                if (t.getIdentifier().contentEquals("println")) ctx.report(t, "No println");
                                return super.visitMemberSelect(t, v);
                            }
                        }.scan(ctx.tree(), null);
                    }
                }
                """);
        write("rules/Ordered.java", """
                package demo.rules;
                import dev.jpm.format.api.*;

                public class Ordered implements RuleSet {
                    public void register(Rules rules) {
                        rules.addBefore("JavaFormat", new Formatter() {
                            public String id() { return "Banner"; }
                            public String format(Context ctx) {
                                return ctx.source().startsWith("// banner") ? ctx.source() : "// banner\\n" + ctx.source();
                            }
                        });
                    }
                }
                """);
        Workspace ws = open();
        List<String> ids = ws.registry.rules.all().stream().map(Lint::id).toList();
        assertEquals(ids.indexOf("JavaFormat") - 1, ids.indexOf("Banner"));
        assertTrue(ids.contains("NoPrintln"));

        Engine.Result r =
                ws.engine.run("src/A.java", "class A { void f() { System.out.println(); } }", Engine.Mode.FORMAT);
        assertEquals("// banner\nclass A {\n    void f() {\n        System.out.println();\n    }\n}\n", r.output());
        assertEquals(List.of("4:9 custom/NoPrintln No println"), r.findings().stream().map(Finding::brief).toList());
        assertEquals(Severity.ERROR, r.findings().getFirst().severity());
        assertTrue(Files.isDirectory(dir.resolve(".cache/format/rules")));
    }

    @Test
    void customRuleCompileErrorsAreReadable() throws IOException {
        write("rules/Bad.java", "public class Bad implements dev.jpm.format.api.Lint { }");
        FormatException e = assertThrows(FormatException.class, this::open);
        assertTrue(e.getMessage().startsWith("Could not compile the custom rules:\n  Bad.java:1:"), e.getMessage());
    }

    @Test
    void cacheSkipsUnchangedFiles() {
        Workspace ws = open();
        Cache c = Cache.open(dir, ws.cacheKey, Map.of());
        Engine.Result r = ws.engine.run("A.java", "class A { void f() { int x; } }\n", Engine.Mode.CHECK);
        c.put("A.java", r.output(), false, r.findings());
        c.save();
        Cache again = Cache.open(dir, ws.cacheKey, Map.of());
        Cache.Entry e = again.get("A.java", "class A { void f() { int x; } }\n");
        assertEquals(r.findings(), e.findings());
        assertNull(again.get("A.java", "class B {}\n"));
        assertNull(Cache.open(dir, ws.cacheKey, Map.of("A.java", "changed"))
                .get("A.java", "class A { void f() { int x; } }\n"));
        assertNull(Cache.open(dir, "other-config", Map.of()).get("A.java", "class A { void f() { int x; } }\n"));
    }

    @Test
    void snapshotTests() throws IOException {
        Path in = write(
                "rules/test/Sample.java",
                "class Sample { void f() { int unusedX; if (b == true) {} } boolean b; }\n"
        );
        Workspace ws = open();
        assertEquals(0, SnapshotTests.run(ws, null, false));
        assertEquals("""
                class Sample {
                    void f() {
                        int unusedX;
                        if (b == true) {
                        }
                    }

                    boolean b;
                }
                """, Files.readString(in.resolveSibling("Sample.expected.java")));
        String findings = Files.readString(in.resolveSibling("Sample.findings"));
        assertTrue(findings.contains("1:1 format/JavaFormat Code is not formatted\n"), findings);
        assertTrue(
                findings.contains("complexity/PointlessBooleanExpression 'b == true' can be simplified to 'b'\n"),
                findings
        );
        assertEquals(0, SnapshotTests.run(ws, null, false));
        Files.writeString(in.resolveSibling("Sample.expected.java"), "changed\n");
        PrintStream err = System.err;
        try {
            System.setErr(new PrintStream(new ByteArrayOutputStream()));
            assertEquals(1, SnapshotTests.run(ws, null, false));
            assertEquals(0, SnapshotTests.run(ws, null, true));
        } finally {
            System.setErr(err);
        }
        assertFalse(ws.files(List.of()).contains(in), "rule test inputs are not formatted");
    }

    @Test
    void reporters() {
        Workspace ws = open();
        Engine.Result r = ws.engine.run(
                "src/A.java",
                "class A { boolean b; boolean f() { return b == true; } }\n",
                Engine.Mode.CHECK
        );
        List<Engine.Result> rs = List.of(r);
        Reporter.Summary sum = new Reporter.Summary(1, 1, true, 5);

        ByteArrayOutputStream json = new ByteArrayOutputStream();
        Reporter.named("json").report(rs, sum, ws.registry, new PrintStream(json, true, StandardCharsets.UTF_8));
        Map<String, Object> parsed = Json.object(json.toString(StandardCharsets.UTF_8), "json");
        @SuppressWarnings("unchecked") List<Map<String, Object>> fs =
                (List<Map<String, Object>>) parsed.get("findings");
        assertEquals(r.findings(), fs.stream().map(Reporter::fromJson).toList());

        ByteArrayOutputStream sarif = new ByteArrayOutputStream();
        Reporter.named("sarif").report(rs, sum, ws.registry, new PrintStream(sarif, true, StandardCharsets.UTF_8));
        Map<String, Object> s = Json.object(sarif.toString(StandardCharsets.UTF_8), "sarif");
        assertEquals("2.1.0", s.get("version"));
        assertTrue(
                sarif.toString(StandardCharsets.UTF_8).contains("\"ruleId\": \"complexity/PointlessBooleanExpression\"")
        );

        ByteArrayOutputStream gh = new ByteArrayOutputStream();
        Reporter.named("github").report(rs, sum, ws.registry, new PrintStream(gh, true, StandardCharsets.UTF_8));
        assertTrue(
                gh.toString(StandardCharsets.UTF_8).contains("::warning "
                        + "file=src/A.java,line=1,col=43,endLine=1,endColumn=52,title=lint/complexity/PointlessBooleanExpression::'b "
                        + "== true' can be simplified to 'b'"),
                gh.toString(StandardCharsets.UTF_8)
        );
        assertEquals("a%3Ab%2Cc%0Ad", Reporter.Github.prop("a:b,c\nd"));
        assertThrows(FormatException.class, () -> Reporter.named("xml"));
    }

    @Test
    void jsonc() {
        Object v = Json.parse("// c\n{ \"a\": [1, 2.5, true, null, \"x\\n\\u0041\",], /* b */ \"b\": {}, }", "t");
        assertEquals("{\"a\":[1,2.5,true,null,\"x\\nA\"],\"b\":{}}", Json.write(v));
        assertThrows(FormatException.class, () -> Json.parse("{\"a\" 1}", "t"));
    }

    @Test
    void languageServer() throws IOException {
        Files.writeString(dir.resolve("project.jsonc"), "{ \"name\": \"demo\" }");
        String uri = dir.resolve("src/L.java").toUri().toString();
        String text = "class L { void f() { if (b == true) {} } boolean b; }\n";
        StringBuilder in = new StringBuilder();
        for (String m : List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                        + Json.quote(dir.toUri().toString()) + "}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + ",\"languageId\":\"java\",\"version\":1,\"text\":" + Json.quote(text)
                        + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/formatting\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"textDocument/codeAction\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri)
                        + "},\"range\":{\"start\":{\"line\":0,\"character\":0},\"end\":{\"line\":0,\"character\":50}}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"nope\"}",
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"shutdown\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}"
        )) {
            in.append("Content-Length: ")
                    .append(m.getBytes(StandardCharsets.UTF_8).length)
                    .append("\r\n\r\n")
                    .append(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = new Lsp(new ByteArrayInputStream(in.toString().getBytes(StandardCharsets.UTF_8)), out).run();
        assertEquals(0, code);
        String o = out.toString(StandardCharsets.UTF_8);
        assertTrue(o.contains("\"method\":\"textDocument/publishDiagnostics\""), o);
        assertTrue(o.contains("\"code\":\"complexity/PointlessBooleanExpression\""), o);
        assertTrue(
                o.contains(
                        "\"newText\":\"class L {\\n    void f() {\\n        if (b == true) {\\n        }\\n    }\\n\\n "
                                + "   boolean "
                                + "b;\\n}\\n\""
                ),
                o
        );
        assertTrue(o.contains("\"title\":\"Simplify (PointlessBooleanExpression)\""), o);
        assertTrue(o.contains("\"id\":4,\"error\":{") && o.contains("-32601"), o);
    }

    @Test
    void languageServerKeepsUpWithTyping() throws IOException {
        Files.writeString(dir.resolve("project.jsonc"), "{ \"name\": \"demo\" }");
        String uri = dir.resolve("src/T.java").toUri().toString();
        String q = Json.quote(uri);
        String range = "\"range\":{\"start\":{\"line\":0,\"character\":0},\"end\":{\"line\":0,\"character\":60}}";
        List<String> msgs = new ArrayList<>(List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                        + Json.quote(dir.toUri().toString())
                        + ",\"capabilities\":{\"textDocument\":{\"codeAction\":{\"resolveSupport\":{\"properties\":[\"edit\"]}}}}}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":" + q
                        + ",\"languageId\":\"java\",\"version\":1,\"text\":\"class T {}\\n\"}}}"
        ));
        String typed = "class T { void f() { if (b == true) {} } boolean b; }\n";
        for (int i = 2; i <= 5; i++) {
            msgs.add("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didChange\",\"params\":{\"textDocument\":{\"uri\":"
                    + q + ",\"version\":" + i + "},\"contentChanges\":[{\"text\":" + Json.quote(typed) + "}]}}");
        }
        msgs.addAll(List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/codeAction\",\"params\":{\"textDocument\":{\"uri\":"
                        + q + "}," + range + ",\"context\":{\"diagnostics\":[]}}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"$/cancelRequest\",\"params\":{\"id\":2}}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"textDocument/codeAction\",\"params\":{\"textDocument\":{\"uri\":"
                        + q + "}," + range + ",\"context\":{\"diagnostics\":[],\"only\":[\"quickfix\"]}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"textDocument/codeAction\",\"params\":{\"textDocument\":{\"uri\":"
                        + q + "}," + range + ",\"context\":{\"diagnostics\":[]}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"codeAction/resolve\",\"params\":{\"title\":\"Format and "
                        + "apply safe fixes (jpm format)\",\"kind\":\"source.fixAll\",\"data\":{\"uri\":" + q + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"shutdown\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}"
        ));
        StringBuilder in = new StringBuilder();
        for (String m : msgs) {
            in.append("Content-Length: ")
                    .append(m.getBytes(StandardCharsets.UTF_8).length)
                    .append("\r\n\r\n")
                    .append(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = new Lsp(new ByteArrayInputStream(in.toString().getBytes(StandardCharsets.UTF_8)), out).runBuffered();
        assertEquals(0, code);
        String o = out.toString(StandardCharsets.UTF_8);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (String frame : o.split("Content-Length: \\d+\r\n\r\n")) {
            if (!frame.isEmpty()) messages.add(Json.object(frame, "LSP message"));
        }
        assertEquals(
                2,
                messages.stream()
                        .filter(m -> "textDocument/publishDiagnostics".equals(m.get("method")))
                        .count(),
                o
        );
        Map<Object, Map<String, Object>> byId = new HashMap<>();
        for (Map<String, Object> m : messages)
            if (m.containsKey("id")) byId.put(m.get("id"), m);
        assertEquals(-32800L, ((Map<?, ?>) byId.get(2L).get("error")).get("code"), o);
        List<?> quickfixes = (List<?>) byId.get(3L).get("result");
        assertEquals(
                List.of("quickfix"),
                quickfixes.stream().map(a -> ((Map<?, ?>) a).get("kind")).distinct().toList(),
                o
        );
        Map<?, ?> fixAll = ((List<?>) byId.get(4L).get("result"))
                .stream()
                .map(a -> (Map<?, ?>) a)
                .filter(a -> "source.fixAll".equals(a.get("kind")))
                .findFirst()
                .orElseThrow();
        assertFalse(fixAll.containsKey("edit"), o);
        assertEquals(Map.of("uri", uri), fixAll.get("data"));
        Map<?, ?> resolved = (Map<?, ?>) byId.get(5L).get("result");
        assertTrue(String.valueOf(resolved.get("edit")).contains("boolean b;"), o);
    }

    @Test
    void languageServerLeavesTheManifestToJpmLsp() throws IOException {
        Path manifest = dir.resolve("project.jsonc");
        Files.writeString(manifest, "{}\n");
        List<Path> asked = new ArrayList<>();
        StringBuilder in = new StringBuilder();
        for (String m : List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"clientInfo\":{\"name\":\"jpm\"},\"rootUri\":"
                        + Json.quote(dir.toUri().toString()) + "}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(manifest.toUri().toString())
                        + ",\"languageId\":\"jsonc\",\"version\":1,\"text\":\"{}\\n\"}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"shutdown\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}"
        ))
            in.append("Content-Length: ").append(m.length()).append("\r\n\r\n").append(m);
        Function<Path, List<Problem>> checker = d -> {
            asked.add(d);
            return List.of();
        };
        int code =
                new Lsp(
                        new ByteArrayInputStream(in.toString().getBytes(StandardCharsets.UTF_8)),
                        new ByteArrayOutputStream(),
                        checker,
                        Runnable::run
                )
                        .run();
        assertEquals(0, code);
        assertEquals(List.of(), asked);
    }

    @Test
    void languageServerShowsJpmsProblemsInTheManifest() throws IOException {
        Path manifest = dir.resolve("project.jsonc");
        String text = "{\n  \"name\": \"demo\",\n  \"dependencies\": { \"g:a\": \"1\" }\n}\n";
        Files.writeString(manifest, text);
        String uri = manifest.toUri().toString();
        List<Path> asked = new ArrayList<>();
        Function<Path, List<Problem>> checker = d -> {
            asked.add(d);
            return List.of(
                    new Problem("warning", "g:a is not pinned", manifest, 3, null, "use a range", "dependencies"),
                    new Problem(
                            "error",
                            "in another file",
                            dir.resolve("core/project.jsonc"),
                            1,
                            null,
                            null,
                            "manifest"
                    )
            );
        };
        StringBuilder in = new StringBuilder();
        for (String m : List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                        + Json.quote(dir.toUri().toString()) + "}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + ",\"languageId\":\"jsonc\",\"version\":1,\"text\":" + Json.quote(text)
                        + "}}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didSave\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"shutdown\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}"
        )) {
            in.append("Content-Length: ")
                    .append(m.getBytes(StandardCharsets.UTF_8).length)
                    .append("\r\n\r\n")
                    .append(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code =
                new Lsp(
                        new ByteArrayInputStream(in.toString().getBytes(StandardCharsets.UTF_8)),
                        out,
                        checker,
                        Runnable::run
                )
                        .run();
        assertEquals(0, code);
        assertEquals(List.of(dir, dir), asked);
        String o = out.toString(StandardCharsets.UTF_8);
        List<Object> published = new ArrayList<>();
        for (String frame : o.split("Content-Length: \\d+\r\n\r\n")) {
            if (frame.isEmpty()) continue;
            Map<String, Object> msg = Json.object(frame, "LSP message");
            if ("textDocument/publishDiagnostics".equals(msg.get("method"))) published.add(msg.get("params"));
        }
        Map<String, Object> expected = Map.of(
                "uri",
                uri,
                "diagnostics",
                List.of(Map.of(
                        "range",
                        Map.of(
                                "start",
                                Map.of("line", 2L, "character", 2L),
                                "end",
                                Map.of("line", 2L, "character", 32L)
                        ),
                        "severity",
                        2L,
                        "source",
                        "jpm",
                        "code",
                        "dependencies",
                        "message",
                        "g:a is not pinned (use a range)"
                ))
        );
        List<Object> withProblems = published.stream()
                .filter(m -> !m.equals(Map.of("uri", uri, "diagnostics", List.of())))
                .toList();
        assertEquals(List.of(expected), withProblems.stream().distinct().toList(), o);
        assertEquals(expected, published.getLast(), o);
        assertFalse(o.contains("in another file"), o);
    }

    @Test
    void languageServerHandlesEveryFileJpmFormatFormats() throws IOException {
        Files.writeString(dir.resolve("project.jsonc"), "{ \"name\": \"demo\" }");
        String uri = dir.resolve("src/app.properties").toUri().toString();
        String other = dir.resolve("notes.txt").toUri().toString();
        String text = "a=1\nb = 2\nc=3\n";
        StringBuilder in = new StringBuilder();
        for (String m : List.of(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                        + Json.quote(dir.toUri().toString()) + "}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + ",\"languageId\":\"properties\",\"version\":1,\"text\":" + Json.quote(text)
                        + "}}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(other) + ",\"languageId\":\"plaintext\",\"version\":1,\"text\":\"b = 2\"}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/formatting\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(uri) + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"textDocument/formatting\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(other) + "}}}",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"shutdown\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}"
        )) {
            in.append("Content-Length: ")
                    .append(m.getBytes(StandardCharsets.UTF_8).length)
                    .append("\r\n\r\n")
                    .append(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = new Lsp(new ByteArrayInputStream(in.toString().getBytes(StandardCharsets.UTF_8)), out).run();
        assertEquals(0, code);
        String o = out.toString(StandardCharsets.UTF_8);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (String frame : o.split("Content-Length: \\d+\r\n\r\n")) {
            if (!frame.isEmpty()) messages.add(Json.object(frame, "LSP message"));
        }
        List<Object> published = messages.stream()
                .filter(m -> "textDocument/publishDiagnostics".equals(m.get("method")))
                .map(m -> m.get("params"))
                .toList();
        Map<String, Object> line2 =
                Map.of("start", Map.of("line", 1L, "character", 0L), "end", Map.of("line", 1L, "character", 5L));
        assertEquals(
                List.of(Map.of(
                        "uri",
                        uri,
                        "diagnostics",
                        List.of(Map.of(
                                "range",
                                line2,
                                "severity",
                                1L,
                                "source",
                                "jpm-format",
                                "code",
                                "style/SpotlessSteps",
                                "message",
                                "Not formatted by properties"
                        ))
                )),
                published,
                o
        );
        Map<Object, Object> results = new HashMap<>();
        for (Map<String, Object> m : messages)
            if (m.containsKey("id")) results.put(m.get("id"), m.get("result"));
        assertEquals(
                List.of(Map.of(
                        "range",
                        Map.of(
                                "start",
                                Map.of("line", 0L, "character", 0L),
                                "end",
                                Map.of("line", 3L, "character", 0L)
                        ),
                        "newText",
                        "a=1\nb=2\nc=3\n"
                )),
                results.get(2L),
                o
        );
        assertEquals(List.of(), results.get(3L), o);
    }

    @Test
    void eachBlockOfLinesAStepWouldChangeIsAFinding() throws IOException {
        List<String> briefs = new ArrayList<>();
        Workspace ws = open();
        Engine.Result check = ws.engine.run("a.properties", "a = 1\nb=2\nc=3\nd = 4\ne = 5\n", Engine.Mode.CHECK);
        for (Finding f : check.findings())
            briefs.add(f.line() + "-" + f.endLine() + ":" + f.endColumn() + " " + f.message());
        assertEquals(List.of("1-1:6 Not formatted by properties", "4-5:6 Not formatted by properties"), briefs);
        String fixed = "a = 1\nb=2\nc=3\nd = 4\ne = 5\n";
        for (Finding f : check.findings().reversed()) {
            Fix.Edit e = f.fix().edits().getFirst();
            fixed = fixed.substring(0, e.start()) + e.replacement() + fixed.substring(e.end());
        }
        assertEquals("a=1\nb=2\nc=3\nd=4\ne=5\n", fixed, "each fix formats its own lines");
        assertEquals(3, SpotlessSteps.lineEnd("a=1\r\nb", 0, 5));
        assertEquals(1, SpotlessSteps.lineEnd("a", 0, 1));
        assertEquals(0, SpotlessSteps.lineEnd("\n", 0, 0));
    }
}
