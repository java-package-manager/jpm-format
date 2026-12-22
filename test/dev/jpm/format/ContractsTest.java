package dev.jpm.format;

import dev.jpm.format.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The rules about nullness annotations and method contracts, on a project that has the annotations of JetBrains, JSpecify
 * and JSR 305. In a source, {@code »} marks where a finding starts.
 */
class ContractsTest {
    @TempDir
    Path dir;

    @BeforeEach
    void annotations() throws IOException {
        String use = "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) public @interface ";
        write("org/jspecify/annotations/Nullable.java", "package org.jspecify.annotations; " + use + "Nullable {}");
        write("org/jspecify/annotations/NonNull.java", "package org.jspecify.annotations; " + use + "NonNull {}");
        write("org/jspecify/annotations/NullMarked.java", "package org.jspecify.annotations; public @interface NullMarked {}");
        write("org/jspecify/annotations/NullUnmarked.java", "package org.jspecify.annotations; public @interface NullUnmarked {}");
        String both = "@java.lang.annotation.Target({java.lang.annotation.ElementType.METHOD, java.lang.annotation.ElementType.FIELD,"
                + " java.lang.annotation.ElementType.PARAMETER, java.lang.annotation.ElementType.TYPE_USE}) public @interface ";
        write("org/jetbrains/annotations/NotNull.java", "package org.jetbrains.annotations; " + both + "NotNull {}");
        write("org/jetbrains/annotations/Nullable.java", "package org.jetbrains.annotations; " + both + "Nullable {}");
        write("org/jetbrains/annotations/NotNullByDefault.java", "package org.jetbrains.annotations; public @interface NotNullByDefault {}");
        write("org/jetbrains/annotations/CheckReturnValue.java", "package org.jetbrains.annotations; public @interface CheckReturnValue {}");
        write("org/jetbrains/annotations/Contract.java", """
                package org.jetbrains.annotations;
                public @interface Contract { String value() default ""; boolean pure() default false; String mutates() default ""; }""");
        write("org/jetbrains/annotations/Range.java", "package org.jetbrains.annotations; " + use + "Range { long from(); long to(); }");
        write("org/intellij/lang/annotations/Pattern.java", "package org.intellij.lang.annotations; public @interface Pattern { String value(); }");
        write("org/intellij/lang/annotations/RegExp.java",
                "package org.intellij.lang.annotations; public @interface RegExp { String prefix() default \"\"; String suffix() default \"\"; }");
        write("org/intellij/lang/annotations/Identifier.java",
                "package org.intellij.lang.annotations; @Pattern(\"[a-z]+\") public @interface Identifier {}");
        write("javax/annotation/meta/When.java", "package javax.annotation.meta; public enum When { ALWAYS, UNKNOWN, MAYBE, NEVER }");
        write("javax/annotation/meta/TypeQualifierDefault.java", """
                package javax.annotation.meta;
                public @interface TypeQualifierDefault { java.lang.annotation.ElementType[] value() default {}; }""");
        write("javax/annotation/meta/TypeQualifierNickname.java", "package javax.annotation.meta; public @interface TypeQualifierNickname {}");
        write("javax/annotation/Nonnull.java", "package javax.annotation; public @interface Nonnull { meta.When when() default meta.When.ALWAYS; }"
                .replace("meta.When", "javax.annotation.meta.When"));
        write("p/Lib.java", """
                package p;
                import org.jetbrains.annotations.*;
                public class Lib {
                    public static @Nullable String find(String key) { return key.isEmpty() ? null : key; }
                    public static void take(@NotNull String s) {}
                    public static boolean blank(String s) { return s == null || s.isEmpty(); }
                    public static void check(Object o) { if (o == null) throw new IllegalArgumentException(); }
                    public static String orEmpty(String s) { return s == null ? "" : s; }
                    public static String trimmed(String s) { if (s == null) return null; return s.trim(); }
                    public static int twice(int n) { return n * 2; }
                    public static int parsed(String s) { return Integer.parseInt(s); }
                    public static int count; public static int next() { return ++count; }
                    @Contract("null -> fail") public static native void verify(Object o);
                    @Contract(pure = true) public native int size();
                    @Contract(value = "null -> fail; _ -> param1", pure = true) public static native <T> T same(T t);
                    public @Nullable String name;
                    public @Nullable String getName() { return name; }
                }""");
    }

    private void write(String path, String text) throws IOException {
        Path file = dir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private List<Finding> check(String source, String rule, String category) throws IOException {
        write("q/Use.java", source);
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"" + category + "\": {\"" + rule + "\": \"warn\"}}}}";
        Engine engine = new Engine(project, Config.of(dir, Json.object(config, "test"), registry.rules), registry, true, w -> {
        });
        return engine.run("q/Use.java", source, Engine.Mode.CHECK).findings().stream()
                .filter(f -> f.rule().equals(rule) || f.rule().equals("RuleCrash") || f.rule().equals("ParseError")).toList();
    }

    /**
     * Checks that {@code rule} reports where {@code body} has {@code »} and nowhere else, and gives the messages.
     */
    private List<String> marked(String rule, String category, String body) throws IOException {
        String text = "package q; import p.Lib; import java.util.*; import org.jetbrains.annotations.*;\n" + body;
        List<Integer> expected = new ArrayList<>();
        StringBuilder source = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '»') expected.add(source.length());
            else source.append(c);
        }
        List<Finding> found = check(source.toString(), rule, category);
        assertEquals(expected.stream().map(o -> at(source, o)).toList(),
                found.stream().map(f -> at(source, f.start())).toList(), () -> found.stream().map(Finding::brief).toList().toString());
        return found.stream().map(Finding::message).toList();
    }

    private static String at(CharSequence source, int offset) {
        String before = source.subSequence(0, offset).toString(), after = source.subSequence(offset, source.length()).toString();
        return before.lines().count() + ": " + after.lines().findFirst().orElse("");
    }

    private List<String> nullability(String body) throws IOException {
        return marked("Nullability", "correctness", body);
    }

    @Test
    void whatMayBeNullIsReportedWhereItMayNotBe() throws IOException {
        assertEquals(List.of(
                "'length' of 'Lib.find(k)' may produce 'NullPointerException': 'find' is annotated as @Nullable",
                "'trim' of 's' may produce 'NullPointerException': 'find' is annotated as @Nullable",
                "Argument 't' may be null, but parameter 's' is annotated as @NotNull: 'find' is annotated as @Nullable",
                "'Lib.find(k)' may be null, but the method's result is annotated as @NotNull: 'find' is annotated as @Nullable",
                "'Lib.find(k)' may be null, but 'field' is annotated as @NotNull: 'find' is annotated as @Nullable",
                "Unboxing of 'n' may produce 'NullPointerException': 'n' is annotated as @Nullable",
                "'length' of 'x' may produce 'NullPointerException': it is null on a path to here"), nullability("""
                        class Use {
                            @NotNull String field = "";
                            void deref(String k) { »Lib.find(k).length(); Lib.find(k).length(); String s = Lib.find("s"); »s.trim(); s.trim(); }
                            void pass(String k) { String t = Lib.find(k); Lib.take(»t); Lib.take(t); }
                            @NotNull String give(String k) { return »Lib.find(k); }
                            void store(String k) { field = »Lib.find(k); }
                            int unbox(@Nullable Integer n) { return »n + 1; }
                            void checked(String x) { if (x == null) System.out.println(); »x.length(); }
                        }"""));
    }

    @Test
    void checksAreUnderstood() throws IOException {
        nullability("""
                class Use {
                    void a(@Nullable String s) { if (s != null) s.trim(); if (s == null) return; s.trim(); }
                    void b(@Nullable String s) { if (s == null || s.isEmpty()) return; s.trim(); }
                    void c(@Nullable String s) { boolean ok = s != null && !s.isEmpty(); if (ok) s.trim(); if (!ok) »s.trim(); }
                    void d(@Nullable Object o) { if (o instanceof String s && !s.isEmpty()) o.hashCode(); if (!(o instanceof String t)) return; o.hashCode(); }
                    int e(@Nullable String s) { return s == null ? 0 : s.length(); }
                    void f(@Nullable String s) { Objects.requireNonNull(s); s.trim(); }
                    void g(@Nullable String s) { String t = Objects.requireNonNullElse(s, ""); t.trim(); }
                    void h(@Nullable String s) { while (s == null) s = Lib.find(""); s.trim(); }
                    void i(@Nullable String s) { String t = s; if (t == null) return; s.trim(); }
                    void j(@Nullable String s) { switch (s) { case null -> {} case "a" -> s.trim(); default -> s.trim(); } }
                    void k(@Nullable String s) { switch (»s) { default -> s.trim(); } }
                    void l(@Nullable String s) { if (s != null) { Runnable r = () -> s.trim(); } Runnable q = () -> »s.trim(); }
                    void m(boolean b) { String s = null; if (b) s = "x"; if (b) s.trim(); »s.trim(); }
                    void n(@Nullable String s) { assert s != null; s.trim(); }
                    void o(@Nullable String s) { try { s = "a"; } catch (RuntimeException e) { s = "b"; } finally { System.out.println(); } s.trim(); }
                    void p(Lib l) { if (l.getName() != null) l.getName().trim(); if (l.name != null) l.name.trim(); »l.getName().trim(); }
                    void q(@Nullable String s, String t) { if (Objects.equals(s, null)) return; for (;;) { if (s != null) break; } s.trim(); }
                }""");
    }

    @Test
    void contractsCarryNullThroughCalls() throws IOException {
        nullability("""
                class Use {
                    void a(@Nullable String s) { if (Lib.blank(s)) return; s.trim(); }
                    void b(@Nullable String s) { Lib.check(s); s.trim(); }
                    void c(@Nullable String s) { Lib.orEmpty(s).trim(); »Lib.trimmed(s).trim(); Lib.trimmed("a").trim(); }
                    void d(@Nullable String s) { Lib.verify(s); s.trim(); }
                    void e(@Nullable String s) { Lib.same(s).trim(); }
                    void f(@Nullable String s) { if (!ok(s)) return; »s.trim(); }
                    boolean ok(String s) { return s != null; }
                    void g(@Nullable String s) { if (!sure(s)) return; s.trim(); }
                    private boolean sure(String s) { return s != null; }
                    void h(@Nullable String s) { if (s == null) stop(); s.trim(); }
                    private static void stop() { throw new IllegalStateException(); }
                    interface Pointers { @Contract("_, !null -> !null") @Nullable String get(String k, @Nullable String other); }
                    void j(Pointers p, String t) { p.get("", t).trim(); »p.get("", null).trim(); t.trim(); }
                    interface Offline { @Nullable String place(); } interface Entity { @NotNull String place(); } interface Player extends Offline, Entity {}
                    void k(Player p, Offline o) { p.place().trim(); »o.place().trim(); }
                    void l(boolean b, String[] all) { String pair = b ? "" : null; for (String s : all) { if (s == pair) s.trim(); } }
                    void i(@Nullable String s) { if (s == null) round(3); »s.trim(); }
                    private static int round(int n) { return n == 0 ? 0 : square(n - 1); }
                    private static int square(int n) { return n == 0 ? 0 : round(n - 1); }
                }""");
    }

    @Test
    void defaultsAndTypeUseAnnotations() throws IOException {
        nullability("""
                @org.jspecify.annotations.NullMarked class Use {
                    void take(String s) {}
                    String a(String k) { take(»Lib.find(k)); return »Lib.find("a"); }
                    @org.jspecify.annotations.NullUnmarked String b(String k) { return Lib.find(k); }
                    void c(List<@org.jspecify.annotations.Nullable String> l, List<String> m) { »l.get(0).trim(); m.get(0).trim();
                        for (String s : l) »s.trim(); for (String s : m) s.trim(); }
                    void d(@org.jspecify.annotations.Nullable String[] a, String @org.jspecify.annotations.Nullable [] b) {
                        »a[0].trim(); a.clone(); »b.clone(); b[0].trim(); }
                    @Override public boolean equals(Object o) { return super.equals(o); }
                    boolean e(Use u, String k) { return u.equals(Lib.find(k)); }
                    <T> T f(T t) { return t; }
                    Void g() { return null; }
                }""");
        nullability("""
                @NotNullByDefault class Use { String a(String k) { return »Lib.find(k); } }""");
        nullability("""
                @Use.Fields class Use {
                    @javax.annotation.Nonnull @javax.annotation.meta.TypeQualifierDefault(java.lang.annotation.ElementType.FIELD) @interface Fields {}
                    @javax.annotation.Nonnull(when = javax.annotation.meta.When.MAYBE) @javax.annotation.meta.TypeQualifierNickname @interface Perhaps {}
                    String f = "", g = "";
                    void a(@Perhaps String s, String t) { if (t.isEmpty()) f = »s; g = t; }
                    String b(String k) { return Lib.find(k); }
                }""");
    }

    @Test
    void annotationsInClassFiles() throws IOException {
        write("lib/r/Api.java", """
                package r; import org.jspecify.annotations.*;
                @NullMarked public class Api {
                    public static @Nullable Object get(Object o, @Nullable Object p, @Nullable Object... rest) { return p; }
                    public static @Nullable String[] array() { return new String[0]; }
                }""");
        Path classes = Files.createDirectories(dir.resolve("classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", classes.toString(),
                "-sourcepath", dir.toString(), dir.resolve("lib/r/Api.java").toString()));
        String source = "package q; class Use { void f() { r.Api.get(\"\", null); r.Api.get(null, null); r.Api.get(\"\", \"\").hashCode(); r.Api.array()[0].trim(); } }";
        Path src = Files.createDirectories(dir.resolve("main/q"));
        Files.writeString(src.resolve("Use.java"), source);
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("main")), List.of(classes))), null);
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"correctness\": {\"Nullability\": \"warn\"}}}}";
        Engine engine = new Engine(project, Config.of(dir, Json.object(config, "test"), registry.rules), registry, true, w -> {
        });
        assertEquals(List.of(
                        "1:66 Passing 'null' argument to parameter 'arg0' not @Nullable in @NullMarked code",
                        "1:79 'hashCode' of 'r.Api.get(\"\", \"\")' may produce 'NullPointerException': 'get' is annotated as @Nullable",
                        "1:109 'trim' of 'r.Api.array()[0]' may produce 'NullPointerException': the elements of 'array' are annotated as @Nullable"),
                engine.run("main/q/Use.java", source, Engine.Mode.CHECK).findings().stream()
                        .filter(f -> f.rule().equals("Nullability") || f.rule().equals("DataFlowIssue"))
                        .map(f -> f.line() + ":" + f.column() + " " + f.message()).sorted(Comparator.comparingInt(m -> Integer.parseInt(m.substring(2, m.indexOf(' '))))).toList());
    }

    @Test
    void nullabilityIsOffByDefault() throws IOException {
        Registry registry = Registry.builtins();
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        Engine engine = new Engine(project, Config.of(dir, Json.object("{}", "test"), registry.rules), registry, true, w -> {
        });
        String source = "package q; class Use { int f() { return p.Lib.find(\"\").length(); } }";
        write("q/Use.java", source);
        assertEquals(List.of(), engine.run("q/Use.java", source, Engine.Mode.CHECK).findings().stream()
                .map(Finding::rule).filter("Nullability"::equals).toList());
    }

    @Test
    void whatIsNullOnEveryPathIsADataFlowIssue() throws IOException {
        assertEquals(List.of(
                "Method invocation 'trim' will produce 'NullPointerException'",
                "Method invocation 'trim' will produce 'NullPointerException'",
                "Passing a value that is always null to parameter 's' annotated as @NotNull",
                "The call to 'check' always fails, according to its method contract",
                "The call to 'verify' always fails, according to its method contract",
                "Unboxing of 'n' will produce 'NullPointerException'"), marked("DataFlowIssue", "correctness", """
                        class Use {
                            void a(boolean b) { String s = null; if (b) System.out.println(); »s.trim(); }
                            void b(String s) { while (s != null) s = Lib.find(s); »s.trim(); }
                            void c() { String s = null; Lib.take(»s); }
                            void d() { »Lib.check(null); }
                            void e(String s) { if (s == null) »Lib.verify(s); Lib.verify(s); }
                            int f() { Integer n = null; return »n; }
                            void g(boolean b) { String s = null; if (b) s = ""; s.trim(); }
                            void h() { try { Lib.check(null); } catch (RuntimeException e) {} assertThrows(() -> Lib.check(null)); }
                            void assertThrows(Runnable r) {}
                            void i(String s) { for (int k = 0; k < 3; k++) { if (s == null) s = "a"; s.trim(); } }
                            void j(@Nullable String s) { s.trim(); }
                        }"""));
    }

    @Test
    void checksWithAKnownOutcomeAreConstant() throws IOException {
        marked("ConstantValue", "suspicious", """
                class Use {
                    private String f; private volatile String v; private static Object lock;
                    void a(String s) { if (s == null) return; System.out.println(); if (»s != null) {} }
                    void b(String s) { String t = Lib.orEmpty(s); if (»t == null) {} }
                    void c(@NotNull String s) { if (s == null) throw new NullPointerException(); }
                    void d() { if (f == null) { synchronized (lock) { if (f == null) f = ""; } } }
                    void e() { if (v == null) { if (v == null) v = ""; } }
                    void f() { if (f == null) { load(); if (f == null) return; } }
                    void load() { f = ""; }
                    void g(List<String> l) { String last = null; for (String s : l) { if (last != null) {} last = s; } if (last == null) {} }
                    void h() { String s = null; try { s = Lib.find(""); } finally { if (s != null) {} } if (s == null) {} }
                    void i(Object o) { do { if (o == null) break; o = Lib.find(""); } while (o != null); if (»o == null) {} }
                    void j(boolean b) { String s = null; Runnable r = () -> {}; if (b) { s = ""; } if (s == null) {} }
                    void k(String s) { assert s != null; if (s == null) {} }
                    void l(Random r) { String s = ""; if (r.nextBoolean()) s = null; if (r.nextBoolean()) { if (s == null) {} } }
                    void m(String s) { outer: for (;;) { for (;;) { if (s == null) break outer; s = Lib.find(s); } } if (»s == null) {} }
                    void n(int k) { String s = null; switch (k) { case 1: s = "a"; case 2: if (s == null) {} break; default: } if (s == null) {} }
                }""");
    }

    @Test
    void contractsThatCannotBeRight() throws IOException {
        assertEquals(List.of(
                "Invalid contract: the method has 1 parameter, but the clause 'null, _ -> fail' has 2",
                "Invalid contract: A constraint is one of null, !null, true, false and _, not 'nil'",
                "Invalid contract: A contract clause must be in the form 'args -> effect'",
                "Invalid contract: parameter 'n' is primitive and never null, in the clause 'null -> fail'",
                "Invalid contract: parameter 's' is not a boolean, in the clause 'true -> fail'",
                "Invalid contract: 'this' is only for instance methods that return something",
                "Invalid contract: the method returns nothing, so its clauses can only end in 'fail'",
                "Invalid contract: there is no parameter 2",
                "Invalid contract: A pure method must return something"), marked("Contract", "correctness", """
                        abstract class Use {
                            »@Contract("null, _ -> fail") abstract void a(String s);
                            »@Contract("nil -> fail") abstract void b(String s);
                            »@Contract("fail") abstract void c(String s);
                            »@Contract("null -> fail") abstract void d(int n);
                            »@Contract("true -> fail") abstract void e(String s);
                            »@Contract("_ -> this") static Object f(String s) { return s; }
                            »@Contract("_ -> !null") abstract void g(String s);
                            »@Contract("_ -> param2") abstract String h(String s);
                            »@Contract(pure = true) abstract void i(String s);
                            @Contract("null, true -> fail; _, _ -> this") abstract Use j(String s, boolean b);
                            @Contract(" -> new") static Object k() { return new Object(); }
                            @Contract(value = "_ -> param1", pure = true) static <T> T l(T t) { return t; }
                        }"""));
    }

    @Test
    void contractsTheMethodBreaks() throws IOException {
        assertEquals(List.of(
                "The contract clause '_ -> !null' is violated",
                "The contract clause 'null -> fail' is violated",
                "The contract clause 'null -> null' is violated",
                "The contract clause 'null -> true' is violated",
                "The contract clause '_, _ -> param1' is violated",
                "The contract clause '-> this' is violated",
                "The contract clause '-> new' is violated",
                "The contract clause 'null -> null' is violated"), marked("Contract", "correctness", """
                        class Use {
                            @Contract("_ -> !null") String a(String s) { if (s == null) return »null; return s; }
                            @Contract("null -> fail") int b(String s) { if (s == null) return »0; return s.length(); }
                            @Contract("null -> null; !null -> !null") String c(String s) { return »s == null ? "" : s; }
                            @Contract("null -> true") static boolean d(Object o) { return »o != null; }
                            @Contract("_, _ -> param1") String e(String s, String t) { return »t; }
                            @Contract("-> this") Use f() { return »new Use(); }
                            @Contract("-> new") Use g() { return »this; }
                            @Contract("null -> null") Object h(Object o) { return o; }
                            static class Sub extends Use { @Override Object h(Object o) { return »""; } }
                            @Contract("null -> fail; _ -> param1") static <T> T i(T t) { if (t == null) throw new NullPointerException(); return t; }
                            @Contract("null -> fail") static void j(Object o) { Lib.check(o); }
                            @Contract("null -> fail") void k(Object o) { validate(o); }
                            void validate(Object o) {}
                            @Contract("null, _ -> param2; _, _ -> !null") static String l(String a, String b) { return a == null ? b : a; }
                            @Contract("_ -> fail") static void m(String s) { throw new IllegalStateException(s); }
                            @Contract("_ -> fail") void n(String s) { validate(s); }
                            @Contract("null -> false") public boolean equals(Object o) { if (o == this) return true; return o instanceof Use; }
                            @Contract("null, null -> true; null, _ -> false; _, null -> false")
                            static boolean p(Object a, Object b) { if (a == b) return true; if (a == null || b == null) return false; return a.equals(b); }
                            @Contract("null -> null; _ -> !null") static String o(String s) { return s == null ? null : s.trim(); }
                        }"""));
    }

    @Test
    void resultsThatMustBeUsed() throws IOException {
        marked("ResultOfMethodCallIgnored", "suspicious", """
                class Use {
                    @CheckReturnValue int must() { return Lib.next(); }
                    @CheckReturnValue static class All { int a() { return Lib.next(); } @CanIgnoreReturnValue int b() { return Lib.next(); } void c() {} }
                    @interface CanIgnoreReturnValue {}
                    void f(Lib l, All a) {
                        »must(); a.»a(); a.b(); a.c(); Lib.next();
                        l.»size(); Lib.same(l); Lib.»twice(2); Lib.parsed("1"); int n = Lib.twice(3);
                        Lib.»orEmpty(""); overridable(); »fixed(); lazy();
                    }
                    int overridable() { return 1; }
                    private int x;
                    private int fixed() { int y = x; y++; return y; }
                    private int lazy() { if (x == 0) x = 5; return x; }
                }""");
    }

    @Test
    void contradictingNullnessAnnotations() throws IOException {
        assertEquals(List.of(
                "A primitive type is never null: @Nullable says nothing",
                "Both @Nullable and @NotNull",
                "May return null, but overrides 'I.a()', whose result is annotated as @NotNull",
                "Parameter 's' is annotated as @NotNull, but in 'I.b()' it is annotated as @Nullable"), marked("NullableProblems", "correctness", """
                        class Use {
                            »@Nullable int n;
                            @Nullable »@NotNull String s;
                            @Nullable int[] array;
                            interface I { @NotNull String a(); void b(@Nullable String s); @Nullable String c(); void d(@NotNull String s); }
                            static class C implements I {
                                public @Nullable »String a() { return null; } public void b(»@NotNull String s) {}
                                public @NotNull String c() { return ""; } public void d(@Nullable String s) {}
                            }
                        }"""));
    }

    @Test
    void rangesAndPatterns() throws IOException {
        assertEquals(List.of(
                "The value 11 is outside the range of parameter 'n', 0 to 10",
                "The value -1 is outside the range of parameter 'n', 0 to 10",
                "The value 12 is outside the range of 'field', at least 100",
                "The value 0 is outside the range of the result of 'g', at least 1"), marked("UnsatisfiedRange", "correctness", """
                        class Use {
                            static final int BIG = 10 + 1;
                            @Range(from = 100, to = Long.MAX_VALUE) long field;
                            void f(@Range(from = 0, to = 10) int n) { f(5); f(»BIG); f(n > 1 ? »-1 : 3); f(n + 20); field = »12; field = 100; }
                            @Range(from = 1, to = Long.MAX_VALUE) int g() { Runnable r = () -> { return; }; return »0; }
                        }"""));
        assertEquals(List.of(
                "\"A1\" does not match the pattern of parameter 's': [a-z]+",
                "\"x-\" does not match the pattern of 'field': \\w+",
                "Not a regular expression, which parameter 'r' has to be"), marked("PatternValidation", "correctness", """
                        class Use {
                            @org.intellij.lang.annotations.Pattern("\\\\w+") String field = "ok";
                            void f(@org.intellij.lang.annotations.Identifier String s) { f("abc"); f(»"A1"); f(s + "1"); field = »"x" + "-"; }
                            void g(@org.intellij.lang.annotations.RegExp String r) { g("a+"); g(»"(a"); }
                        }"""));
    }
}
