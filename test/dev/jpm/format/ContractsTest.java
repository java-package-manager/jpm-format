package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Severity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rules about nullness annotations and method contracts, on a project that has the annotations of JetBrains, JSpecify
 * and JSR 305. In a source, {@code »} marks where a finding starts.
 */
class ContractsTest {
    @TempDir
    Path dir;

    private List<Path> classpath = List.of();

    @BeforeEach
    void annotations() throws IOException {
        String use = "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) public @interface ";
        write("org/jspecify/annotations/Nullable.java", "package org.jspecify.annotations; " + use + "Nullable {}");
        write("org/jspecify/annotations/NonNull.java", "package org.jspecify.annotations; " + use + "NonNull {}");
        write("index/Positive.java", "package index; public @interface Positive {}");
        write("index/PositiveOrZero.java", "package index; public @interface PositiveOrZero {}");
        write("lombok/NonNull.java", "package lombok; public @interface NonNull {}");
        write(
                "org/jspecify/annotations/NullMarked.java",
                "package org.jspecify.annotations; public @interface NullMarked {}"
        );
        write(
                "org/jspecify/annotations/NullUnmarked.java",
                "package org.jspecify.annotations; public @interface NullUnmarked {}"
        );
        String both = "@java.lang.annotation.Target({java.lang.annotation.ElementType.METHOD, "
                + "java.lang.annotation.ElementType.FIELD,"
                + " java.lang.annotation.ElementType.PARAMETER, java.lang.annotation.ElementType.TYPE_USE}) "
                + "public @interface ";
        write("org/jetbrains/annotations/NotNull.java", "package org.jetbrains.annotations; " + both + "NotNull {}");
        write("org/jetbrains/annotations/Nullable.java", "package org.jetbrains.annotations; " + both + "Nullable {}");
        write(
                "org/jetbrains/annotations/NotNullByDefault.java",
                "package org.jetbrains.annotations; public @interface NotNullByDefault {}"
        );
        write(
                "org/jetbrains/annotations/CheckReturnValue.java",
                "package org.jetbrains.annotations; public @interface CheckReturnValue {}"
        );
        write("org/jetbrains/annotations/Contract.java", """
                package org.jetbrains.annotations;
                public @interface Contract { String value() default ""; boolean pure() default false; String mutates() default ""; }""");
        write(
                "org/jetbrains/annotations/Unmodifiable.java",
                "package org.jetbrains.annotations; " + use + "Unmodifiable {}"
        );
        write(
                "org/jetbrains/annotations/UnmodifiableView.java",
                "package org.jetbrains.annotations; " + use + "UnmodifiableView {}"
        );
        write(
                "org/jetbrains/annotations/Range.java",
                "package org.jetbrains.annotations; " + use + "Range { long from(); long to(); }"
        );
        write(
                "org/intellij/lang/annotations/Pattern.java",
                "package org.intellij.lang.annotations; public @interface Pattern { String value(); }"
        );
        write(
                "org/intellij/lang/annotations/RegExp.java",
                "package org.intellij.lang.annotations; public @interface RegExp { String prefix() default \"\"; "
                        + "String suffix() default \"\"; }"
        );
        write(
                "org/intellij/lang/annotations/Identifier.java",
                "package org.intellij.lang.annotations; @Pattern(\"[a-z]+\") public @interface Identifier {}"
        );
        write(
                "javax/annotation/meta/When.java",
                "package javax.annotation.meta; public enum When { ALWAYS, UNKNOWN, MAYBE, NEVER }"
        );
        write("javax/annotation/meta/TypeQualifierDefault.java", """
                package javax.annotation.meta;
                public @interface TypeQualifierDefault { java.lang.annotation.ElementType[] value() default {}; }""");
        write(
                "javax/annotation/meta/TypeQualifierNickname.java",
                "package javax.annotation.meta; public @interface TypeQualifierNickname {}"
        );
        write(
                "javax/annotation/Nonnull.java",
                "package javax.annotation; public @interface Nonnull { meta.When when() default meta.When.ALWAYS; }"
                        .replace("meta.When", "javax.annotation.meta.When")
        );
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
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), classpath)), null);
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"" + category + "\": {\"" + rule + "\": \"warn\"}}}}";
        Engine engine = new Engine(
                project,
                Config.of(dir, Json.object(config, "test"), registry.rules),
                registry,
                true,
                w -> {
                }
        );
        return engine.run("q/Use.java", source, Engine.Mode.CHECK)
                .findings()
                .stream()
                .filter(f -> f.rule().equals(rule) || f.rule().equals("RuleCrash") || f.rule().equals("ParseError"))
                .toList();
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
        assertEquals(
                expected.stream().map(o -> at(source, o)).toList(),
                found.stream().map(f -> at(source, f.start())).toList(),
                () -> found.stream().map(Finding::brief).toList().toString()
        );
        return found.stream().map(Finding::message).toList();
    }

    private static String at(CharSequence source, int offset) {
        String before = source.subSequence(0, offset).toString(),
                after = source.subSequence(offset, source.length()).toString();
        return before.lines().count() + ": " + after.lines().findFirst().orElse("");
    }

    private List<String> nullability(String body) throws IOException {
        return marked("Nullability", "correctness", body);
    }

    @Test
    void whatMayBeNullIsReportedWhereItMayNotBe() throws IOException {
        assertEquals(
                List.of(
                        "'length' of 'Lib.find(k)' may produce 'NullPointerException': 'find' is annotated as "
                                + "@Nullable",
                        "'trim' of 's' may produce 'NullPointerException': 'find' is annotated as @Nullable",
                        "Argument 't' may be null, but parameter 's' is annotated as @NotNull: 'find' is annotated as "
                                + "@Nullable",
                        "'Lib.find(k)' may be null, but the method's result is annotated as @NotNull: 'find' is "
                                + "annotated as @Nullable",
                        "'Lib.find(k)' may be null, but 'field' is annotated as @NotNull: 'find' is annotated as "
                                + "@Nullable",
                        "Unboxing of 'n' may produce 'NullPointerException': 'n' is annotated as @Nullable",
                        "'length' of 'x' may produce 'NullPointerException': it is null on a path to here"
                ),
                nullability("""
                        class Use {
                            @NotNull String field = "";
                            void deref(String k) { »Lib.find(k).length(); Lib.find(k).length(); String s = Lib.find("s"); »s.trim(); s.trim(); }
                            void pass(String k) { String t = Lib.find(k); Lib.take(»t); Lib.take(t); }
                            @NotNull String give(String k) { return »Lib.find(k); }
                            void store(String k) { field = »Lib.find(k); }
                            int unbox(@Nullable Integer n) { return »n + 1; }
                            void checked(String x) { if (x == null) System.out.println(); »x.length(); }
                        }""")
        );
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
    void contractsNarrowValuesThatAreHeldNowhere() throws IOException {
        nullability("""
                @org.jspecify.annotations.NullMarked
                class Use {
                    interface Services { <T> @Nullable T load(Class<T> type); }
                    static native Services services();
                    static Runnable a() { return Objects.requireNonNull(services().load(Runnable.class), "missing"); }
                    static Runnable b() { return Objects.requireNonNull(services().load(Runnable.class)); }
                    static Runnable c(Runnable other) { return Objects.requireNonNullElse(services().load(Runnable.class), other); }
                    static Runnable d(Runnable other) { return Objects.requireNonNullElseGet(services().load(Runnable.class), () -> other); }
                    static void e() { Lib.same(services().load(Runnable.class)).run(); }
                    static Runnable f() { return »services().load(Runnable.class); }
                }""");
    }

    @Test
    void contractsThatFailOnOnePathDoNotAlwaysFail() throws IOException {
        assertEquals(
                List.of("The call to 'requireNonNullElse' always fails, according to its method contract"),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            enum Kind { UNKNOWN; static native Kind of(String name); }
                            Kind a(String s) { return Objects.requireNonNullElse(Kind.of(s), Kind.UNKNOWN); }
                            Kind b(Kind k, Kind other) { return Objects.requireNonNullElse(k, other); }
                            Kind c(String s) { return Objects.requireNonNullElseGet(Kind.of(s), () -> Kind.UNKNOWN); }
                            Kind d() { return »Objects.requireNonNullElse(null, null); }
                        }""")
        );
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
                    interface Audience { @Contract("_, null -> _; _, !null -> !null") @Nullable String get(String k, @Nullable String other); }
                    void m(Audience a, String t, @Nullable String n) { a.get("", "").trim(); a.get("", java.io.File.separator).trim(); »a.get("", t).trim(); »a.get("", null).trim(); »a.get("", n).trim(); }
                    interface Offline { @Nullable String place(); } interface Entity { @NotNull String place(); } interface Player extends Offline, Entity {}
                    void k(Player p, Offline o) { p.place().trim(); »o.place().trim(); }
                    void l(boolean b, String[] all) { String pair = b ? "" : null; for (String s : all) { if (s == pair) s.trim(); } }
                    void i(@Nullable String s) { if (s == null) round(3); »s.trim(); }
                    private static int round(int n) { return n == 0 ? 0 : square(n - 1); }
                    private static int square(int n) { return n == 0 ? 0 : round(n - 1); }
                }""");
    }

    @Test
    void constantsOfLibrariesThatAreNeverNullAreKnown() throws IOException {
        Path sources = Files.createDirectories(dir.resolve("library/src/lib"));
        Path classes = Files.createDirectories(dir.resolve("library/classes"));
        Files.writeString(sources.resolve("Known.java"), """
                package lib;
                public class Known {
                    public static final Object CREATED, STORED, TERNARY, CAUGHT, SWITCHED;
                    public static final Object NEW = new Object(), ALIAS = NEW, NONE = null, FIRST = early();
                    public static final String TEXT = "a", JOINED = "a" + new Object();
                    public static final Runnable LAMBDA = () -> {};
                    public static final int[] ARRAY = new int[2];
                    public static final Object NESTED = Holder.IT, ELEMENT = new Object[] {null}[0], PASSED = same(null), FOUND = find(1);
                    public static final Object ROUND = round(1), AHEAD = Known.LATER, LATER = new Object();
                    public static Object open = new Object();
                    static {
                        CREATED = create();
                        Object o = new Object();
                        o.hashCode();
                        STORED = o;
                        TERNARY = System.nanoTime() > 0 ? null : new Object();
                        Object c;
                        try { c = new Object(); c.hashCode(); } catch (RuntimeException e) { c = null; }
                        CAUGHT = c;
                        SWITCHED = switch ((int) System.nanoTime()) { case 1 -> null; default -> new Object(); };
                    }
                    private static Object create() { Object o = new Object(); o.hashCode(); return o; }
                    private static Object early() { return null; }
                    private static Object same(Object o) { return o; }
                    private static Object find(long n) { if (n > 1) return null; return new Object(); }
                    private static Object round(int n) { return n > 5 ? new Object() : round(n + 1); }
                    private static class Holder { static final Object IT = new Object(); }
                }""");
        assertEquals(
                0,
                ToolProvider.getSystemJavaCompiler()
                        .run(null, null, null, "-d", classes.toString(), sources.resolve("Known.java").toString())
        );
        Files.delete(sources.resolve("Known.java"));
        classpath = List.of(classes);
        nullability("""
                class Use {
                    interface Audience { @Contract("_, null -> _; _, !null -> !null") @Nullable Object get(String k, @Nullable Object other); }
                    void a(Audience a) {
                        a.get("", Locale.US).hashCode();
                        a.get("", java.nio.charset.StandardCharsets.UTF_8).hashCode();
                        a.get("", lib.Known.CREATED).hashCode();
                        a.get("", lib.Known.STORED).hashCode();
                        a.get("", lib.Known.NEW).hashCode();
                        a.get("", lib.Known.ALIAS).hashCode();
                        a.get("", lib.Known.TEXT).hashCode();
                        a.get("", lib.Known.JOINED).hashCode();
                        a.get("", lib.Known.LAMBDA).hashCode();
                        a.get("", lib.Known.ARRAY).hashCode();
                        a.get("", lib.Known.NESTED).hashCode();
                        »a.get("", lib.Known.TERNARY).hashCode();
                        »a.get("", lib.Known.CAUGHT).hashCode();
                        »a.get("", lib.Known.SWITCHED).hashCode();
                        »a.get("", lib.Known.NONE).hashCode();
                        »a.get("", lib.Known.FIRST).hashCode();
                        »a.get("", lib.Known.ELEMENT).hashCode();
                        »a.get("", lib.Known.PASSED).hashCode();
                        »a.get("", lib.Known.FOUND).hashCode();
                        »a.get("", lib.Known.ROUND).hashCode();
                        »a.get("", lib.Known.AHEAD).hashCode();
                        »a.get("", lib.Known.open).hashCode();
                    }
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
        assertEquals(
                0,
                ToolProvider.getSystemJavaCompiler().run(
                        null,
                        null,
                        null,
                        "-proc:none",
                        "-d",
                        classes.toString(),
                        "-sourcepath",
                        dir.toString(),
                        dir.resolve("lib/r/Api.java").toString()
                )
        );
        String source =
                "package q; class Use { void f() { r.Api.get(\"\", null); r.Api.get(null, null); r.Api.get(\"\", "
                        + "\"\").hashCode(); r.Api.array()[0].trim(); } }";
        Path src = Files.createDirectories(dir.resolve("main/q"));
        Files.writeString(src.resolve("Use.java"), source);
        Project project = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("main")), List.of(classes))),
                null
        );
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"correctness\": {\"Nullability\": \"warn\"}}}}";
        Engine engine = new Engine(
                project,
                Config.of(dir, Json.object(config, "test"), registry.rules),
                registry,
                true,
                w -> {
                }
        );
        assertEquals(
                List.of(
                        "1:66 Passing 'null' argument to parameter 'arg0' not @Nullable in @NullMarked code",
                        "1:79 'hashCode' of 'r.Api.get(\"\", \"\")' may produce 'NullPointerException': 'get' is "
                                + "annotated as @Nullable",
                        "1:109 'trim' of 'r.Api.array()[0]' may produce 'NullPointerException': the elements of "
                                + "'array' are annotated as @Nullable"
                ),
                engine.run("main/q/Use.java", source, Engine.Mode.CHECK)
                        .findings()
                        .stream()
                        .filter(f -> f.rule().equals("Nullability") || f.rule().equals("DataFlowIssue"))
                        .map(f -> f.line() + ":" + f.column() + " " + f.message())
                        .sorted(Comparator.comparingInt(m -> Integer.parseInt(m.substring(2, m.indexOf(' ')))))
                        .toList()
        );
    }

    @Test
    void nullabilityWarnsByDefault() throws IOException {
        Registry registry = Registry.builtins();
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        Engine engine = new Engine(project, Config.of(dir, Json.object("{}", "test"), registry.rules), registry, true,
                w -> {
                });
        String source = "package q; class Use { int f() { return p.Lib.find(\"\").length(); } }";
        write("q/Use.java", source);
        assertEquals(
                List.of(Severity.WARN),
                engine.run("q/Use.java", source, Engine.Mode.CHECK)
                        .findings()
                        .stream()
                        .filter(f -> f.rule().equals("Nullability"))
                        .map(Finding::severity)
                        .toList()
        );
    }

    @Test
    void nonNullAnnotationsWhereThatIsTheDefault() throws IOException {
        assertEquals(
                "@NonNull is redundant: everything that is not @Nullable is non-null in @NullMarked code",
                nullability("""
                        @NullMarked class Use<T extends »@NonNull Object> {
                            static final »@NonNull List<String> KEY = List.of();
                            List<»@NonNull String> a(»@NonNull String s, List<? extends »@NonNull Object> l) { @NonNull String t = s; List<»@NonNull String> u = List.of(t); return u; }
                            »@NonNull String[] b(String »@NonNull [] s, »@NotNull String t) { return s; }
                            »@NonNull T c(T t) { return t; }
                            <X extends @org.jspecify.annotations.Nullable Object> @NonNull X d(@NonNull X x) { return x; }
                            @Override public boolean equals(@NonNull Object o) { return o == this; }
                            @NullUnmarked void e(@NonNull String s, List<@NonNull String> l) {}
                            record R(»@NonNull String s) {}
                            void f(@lombok.NonNull String s, @org.jspecify.annotations.Nullable String t) {}
                        }"""
                        .replace("»@NonNull T c", "@NonNull T c")
                        .replace("@NullUnmarked", "@org.jspecify.annotations.NullUnmarked")
                        .replace("@NullMarked class", "@org.jspecify.annotations.NullMarked class")
                        .replace("@NonNull", "@org.jspecify.annotations.NonNull")
                        .replace("@lombok.@org.jspecify.annotations.NonNull", "@lombok.NonNull")).getFirst()
        );
        nullability("class Use { @NotNull String a(@NotNull String s, List<@NotNull String> l) { return s; } }");
    }

    @Test
    void nullableFinalFieldsThatAreNeverNull() throws IOException {
        assertEquals(
                "'KEY' is never null: it is final and only gets values that are not",
                nullability("""
                        @NotNullByDefault class Use {
                            public static final »@Nullable List<String> KEY = make("a");
                            static List<String> make(String s) { return new ArrayList<>(); }
                            static final @Nullable String FOUND = Lib.find("a"), NONE = null;
                            static final @Nullable String UNKNOWN = System.getProperty("a");
                            @Nullable String notFinal = "";
                            final »@Nullable String a; final @Nullable String b; final »@Nullable String c; final @Nullable String d;
                            Use(String s, @Nullable String t) { a = s; b = t; c = "c"; d = s; }
                            Use(int n) { this.a = "a"; this.b = "b"; if (n > 0) c = "x"; else c = "y"; d = n > 0 ? "d" : null; }
                            record R(@Nullable String s) { R(int n) { this("a"); } }
                        }""").getFirst()
        );
    }

    @Test
    void whatIsNullOnEveryPathIsADataFlowIssue() throws IOException {
        assertEquals(
                List.of(
                        "Method invocation 'trim' will produce 'NullPointerException'",
                        "Method invocation 'trim' will produce 'NullPointerException'",
                        "Passing a value that is always null to parameter 's' annotated as @NotNull",
                        "The call to 'check' always fails, according to its method contract",
                        "The call to 'verify' always fails, according to its method contract",
                        "Unboxing of 'n' will produce 'NullPointerException'"
                ),
                marked("DataFlowIssue", "correctness", """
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
                        }""")
        );
    }

    @Test
    void numbersForWhichAMethodThrows() throws IOException {
        assertEquals(
                List.of(
                        "The call to 'resolve' always fails: it throws if 'i' is less than 1, and it is 0",
                        "The call to 'resolve' always fails: it throws if 'i' is less than 1, and it is -3",
                        "The call to 'resolve' always fails: it throws if 'i' is less than 1, and it is less than 0",
                        "The call to 'through' always fails: it throws if 'i' is less than 1, and it is 0",
                        "The call to 'between' always fails: it throws if 'c' is less than 'a', and it is 'A'",
                        "The call to 'between' always fails: it throws if 'c' is greater than 'z', and it is '{'",
                        "The call to 'not' always fails: it throws if 'n' is 7",
                        "The call to 'new Use' always fails: it throws if 'size' is less than 0, and it is -1"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            static final int NONE = -4 + 1, MIN = 1;
                            Use(int size) { if (0 > size) throw new IllegalArgumentException(); }
                            private Object resolve(int i) { if (i <= 0) { throw new IllegalStateException(); } else return new Object(); }
                            private void through(int i) { resolve(i); }
                            private void between(char c, String s) { if (c < 'a' || c > 'z') throw new IllegalArgumentException(s); }
                            private void not(long n) { if (n != 7) return; throw new IllegalStateException(); }
                            Object a() { return »resolve(0); }
                            void b() { resolve(MIN); »resolve(NONE); }
                            void c(int n) { if (n > 0) resolve(n); if (n < 0) »resolve(n); resolve(n); }
                            void d() { through(1); »through(0); }
                            void e() { between('a', ""); between('m', ""); between('z', ""); »between('A', ""); } void z() { »between((char) 123, ""); }
                            void f() { not(8); »not(7); }
                            void g() { new Use(0); »new Use(-1); }
                            void h(int n) { try { resolve(0); } catch (IllegalStateException e) {} int k = 0; k++; resolve(k); k = n; resolve(k); }
                            void i() { int k = 0; for (int j = 0; j < 3; j++) { if (j > 0) resolve(k); k = j + 1; } resolve(k + 1); }
                            void j(int n) { resolve((byte) n); double d = 0; d = d / 2; resolve((int) d); }
                            private static void quit(int code) { if (code != 0) System.exit(code); }
                            private static void loop(int n) { if (n == 0) while (true) System.out.println(); }
                            private static void die(int code) { if (code != 0) end(); } private static void end() { System.exit(1); }
                            void k() { quit(1); loop(0); die(1); }
                            private int caught(int n) { try { if (n < 0) throw new IllegalStateException(); return 1; } catch (IllegalStateException e) { return 0; } }
                            void l() { caught(-1); overridable(-1); checked(-1); }
                            void overridable(int n) { if (n < 0) throw new IllegalStateException(); }
                            private void checked(int n) { assert n >= 0; if (n < 0 && Lib.count > 0) throw new IllegalStateException(); }
                            private int assigned(int n) { n = Math.abs(n); if (n < 0) throw new IllegalStateException(); return n; }
                            void m() { assigned(-1); }
                        }""")
        );
    }

    @Test
    void whatTheJdkThrowsFor() throws IOException {
        assertEquals(
                List.of(
                        "The call to 'repeat' always fails: it throws if argument 1 is less than 0, and it is -1",
                        "The call to 'new ArrayList' always fails: it throws if argument 1 is less than 0, and it is "
                                + "-2",
                        "The call to 'newFixedThreadPool' always fails: it throws if argument 1 is less than 1, and it "
                                + "is 0",
                        "Passing a value that is always null to 'List.of()', which throws for it",
                        "Passing a value that is always null to 'List.of()', which throws for it",
                        "Passing 'null' to 'Map.of()', which throws for it",
                        "The call to 'substring' always fails: '3' is greater than '2'",
                        "The call to 'sub' always fails: it throws for 'from' 5 and 'to' 3"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            void a(String s) { s.repeat(0); s = »s.repeat(-1); }
                            void b() { new ArrayList<String>(0); new ArrayList<>(List.of()); »new ArrayList<String>(-2); }
                            void c() { »java.util.concurrent.Executors.newFixedThreadPool(0); }
                            void d() { List.of("a", "b"); List.of(»null); }
                            void e(String s) { if (s == null) List.of("a", »s); }
                            void f() { Map.of("a", »null); }
                            void g(String s) { s.substring(2, 2); »s.substring(3, 2); }
                            void h(int n) { sub(3, 5); sub(n, 3); sub(3, 3); »sub(5, 3); }
                            private static int sub(int from, int to) { if (from > to) throw new IllegalArgumentException(); return to - from; }
                            void i(String... all) { List.of(all); String[] none = null; Arrays.asList("a", null); }
                        }""")
        );
    }

    @Test
    void indexesThatAreOutOfBounds() throws IOException {
        assertEquals(
                List.of(
                        "Array index is out of bounds: the index is the length of 'a'",
                        "Array index is out of bounds: the index is 3, and the length is 3",
                        "Array index is out of bounds: the index is 2, and the length is 2",
                        "Array index is out of bounds: the index is -1",
                        "Array index is out of bounds: the index is less than 0",
                        "Array index is out of bounds: the index is not less than the length of 'a'",
                        "Array index is out of bounds: the index is greater than the length of 'a'",
                        "Array index is out of bounds: the index is the length of 'b'",
                        "Array index is out of bounds: the index is the length of 'a'",
                        "Array index is out of bounds: the index is 3, and the length is 3",
                        "Array index is out of bounds: the index is 4, and the length is 4",
                        "Array index is out of bounds: the index is 1, and the length is 1",
                        "Array index is out of bounds: the index is at least 6, and the length is at most 5",
                        "Array index is out of bounds: the index is -1",
                        "Array index is out of bounds: the index is not less than the length of 'a'",
                        "Array index is out of bounds: the index is 120, and the length is 3",
                        "Array index is out of bounds: the index is 2, and the length is 2",
                        "Array index is out of bounds: the index is the length of 'a'",
                        "Array index is out of bounds: the index is the length of 'this.all'",
                        "Array index is out of bounds: the index is 0, and the length is 0",
                        "Array index is out of bounds: on one path, the index is 2, and the length is 1"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            int[] all; volatile int[] shared; final int[] fixed = {1};
                            int a(int[] a) { return »a[a.length]; }
                            void b() { int[] a = new int[3]; a[2] = 1; »a[3] = 1; }
                            void c() { String[] a = {"1", "2"}; a[1].trim(); »a[2].trim(); }
                            void d(int[] a) { »a[-1]++; }
                            void e(int[] a, int i) { if (i < 0) »a[i] += 1; a[i] += 1; }
                            void f(int[] a, int i) { if (i >= a.length) System.out.println(»a[i]); }
                            void g(int[] a, int i) { if (a.length < i) »a[i] = 0; }
                            void h(int[] a) { int[] b = a; int n = a.length; System.out.println(); »b[n] = 1; }
                            void i(int n) { int[] a = new int[n]; »a[n] = 1; }
                            void j() { int[][] a = new int[3][4]; a[2][3] = 1; »a[3][0] = 1; }
                            void k() { int[][] a = new int[3][4]; »a[0][4] = 1; }
                            void l(String[] a) { if (a.length == 1) »a[1].trim(); a[1].trim(); }
                            void m(int n, int i) { if (n <= 5 && i > 5) { int[] a = new int[n]; »a[i] = 1; } }
                            void n(int[] a, String s) { int i = s.indexOf("x"); if (i == -1) »a[i] = 1; a[i] = 1; }
                            void o(int[] a) { »a[a.length + 1] = 1; }
                            void p() { int[] a = new int[3]; char c = 'x'; »a[c] = 1; }
                            void q(boolean b) { int[] a = b ? new int[1] : new int[2]; a[1] = 1; »a[2] = 1; }
                            void r(int[] a) { int i = a.length; Runnable x = () -> System.out.println(»a[i]); }
                            void s() { »this.all[this.all.length] = 1; }
                            void t(String... a) { if (a.length > 0) return; »a[0].trim(); }
                            void u(boolean b) { int[] a = b ? new int[1] : new int[2]; »a[2] = 1; }
                        }""")
        );
    }

    @Test
    void indexesOfListsAndStrings() throws IOException {
        assertEquals(
                List.of(
                        "The call to 'get' always fails: the index is the size of 'l'",
                        "The call to 'charAt' always fails: the index is the length of 's'",
                        "The call to 'get' always fails: the index is 2, and the size is 2",
                        "The call to 'get' always fails: it throws if argument 1 is less than 0, and it is -1",
                        "The call to 'set' always fails: the index is the size of 'l'",
                        "The call to 'remove' always fails: the index is the size of 'l'",
                        "The call to 'add' always fails: the index is greater than the size of 'l'",
                        "The call to 'charAt' always fails: the index is 3, and the length is 3",
                        "The call to 'charAt' always fails: the index is 0, and the length is 0",
                        "The call to 'substring' always fails: the index is greater than the length of 's'",
                        "The call to 'substring' always fails: the index is 4, and the length is 3",
                        "The call to 'subList' always fails: the index is 3, and the size is 2",
                        "The call to 'copyOfRange' always fails: the index is 4, and the length is 3",
                        "The call to 'get' always fails: the index is 3, and the size is 3",
                        "The call to 'get' always fails: the collection is empty",
                        "The call to 'set' always fails: the index is 0, and the size is 0",
                        "The call to 'charAt' always fails: the index is the length of 'b'",
                        "The call to 'get' always fails: the index is 1, and the size is at most 1",
                        "The call to 'charAt' always fails: it throws if argument 1 is less than 0, and it is -1",
                        "The call to 'get' always fails: the index is the size of 'm'"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            static final String ABC = "abc";
                            void a(List<String> l) { »l.get(l.size()); }
                            void b(String s) { »s.charAt(s.length()); }
                            void c() { List.of("a", "b").get(1); »List.of("a", "b").get(2); }
                            void d(List<String> l) { »l.get(-1); }
                            void e(List<String> l) { »l.set(l.size(), ""); }
                            void f(List<String> l) { »l.remove(l.size()); }
                            void g(List<String> l, int i) { l.add(l.size(), ""); if (i > l.size()) »l.add(i, ""); }
                            void h() { ABC.charAt(2); »ABC.charAt(3); }
                            void i(String s) { if (s.isEmpty()) »s.charAt(0); s.charAt(0); }
                            void j(String s, int i) { s.substring(s.length()); s.substring(0, s.length()); if (i > s.length()) »s.substring(i); }
                            void k() { String s = "abc"; s.substring(3); s.substring(1, 3); »s.substring(1, 4); }
                            void l() { List<String> l = Arrays.asList("a", "b"); l.subList(0, 2); »l.subList(0, 3); }
                            void m() { int[] a = {1, 2, 3}; Arrays.copyOfRange(a, 3, 9); »Arrays.copyOfRange(a, 4, 9); }
                            void n() { List<String> l = Collections.nCopies(3, ""); l.get(2); »l.get(3); }
                            void o() { List<String> l = new ArrayList<>(10); »l.get(0); }
                            void p() { List<String> l = new ArrayList<>(); »l.set(0, ""); }
                            void q(StringBuilder b) { »b.charAt(b.length()); }
                            void r(List<String> l) { if (l.size() < 2) »l.get(1); l.get(1); }
                            void s(String s) { int i = s.indexOf("x"); if (i < 0) »s.charAt(i); }
                            void t(List<String> l) { int n = l.size(); List<String> m = l; »m.get(n); }
                        }""")
        );
    }

    @Test
    void indexesThatMayBeRight() throws IOException {
        marked("DataFlowIssue", "correctness", """
                class Use {
                    int[] all; final int[] fixed = {1}; volatile int[] shared;
                    void a(int[] a, int i) { a[a.length - 1] = 1; a[a.length / 2] = 1; if (i <= a.length) a[i] = 1; if (i != a.length) a[i] = 1; if (i > 5) a[i] = 1; a[i] = 1; }
                    void b(int[] a) { int n = a.length; a = new int[n + 1]; a[n] = 1; }
                    void c(int[] a, int i) { if (i >= a.length) a = Arrays.copyOf(a, i + 1); a[i] = 1; }
                    void d(int[] a, int i) { if (i == a.length) i--; a[i] = 1; if (i >= a.length) i = 0; a[i] = 1; }
                    void e() { int n = all.length; grow(); all[n] = 1; } void grow() { all = new int[all.length + 1]; }
                    void f(int n) { if (n == all.length) grow(); all[n] = 1; }
                    void g(List<String> l) { int n = l.size(); l.add(""); l.get(n); }
                    void h(List<String> l) { int n = l.size(); fill(l); l.get(n); } void fill(List<String> l) { l.add(""); }
                    void i(List<String> l) { int n = l.size(); Runnable r = () -> l.add(""); r.run(); l.get(n); }
                    void j(List<String> l, int i) { while (i >= l.size()) l.add(""); l.get(i); }
                    void k(List<String> l) { l.set(l.size(), String.valueOf(l.add(""))); }
                    void l(List<String> l, List<String> m) { l.get(m.size()); int n = l.size(); List<String> o = l; o.add(""); l.get(n); }
                    void m(int[] a, int[] b) { a[b.length] = 1; }
                    void n(int[] a) { int i = a.length; i--; a[i] = 1; i = a.length; a[--i] = 1; int j = a.length; while (j-- > 0) a[j] = 1; }
                    void o(boolean b) { int[] a = b ? new int[1] : new int[3]; a[2] = 1; }
                    void p(int[] a) { try { a[a.length] = 1; } catch (ArrayIndexOutOfBoundsException e) {} }
                    void q(int[] a) { assertThrows(() -> a[a.length] = 1); } void assertThrows(Runnable r) {}
                    @Test(expected = RuntimeException.class) public void r() { int[] a = {}; a[0] = 1; } @interface Test { Class<?> expected(); }
                    void s() { int[][] a = new int[3][4]; a[0] = new int[9]; a[0][5] = 1; int[][] b = new int[3][4]; widen(b); b[0][5] = 1; int[][] c = new int[2][]; c[0] = new int[5]; c[0][4] = 1; }
                    void widen(int[][] a) { a[0] = new int[9]; }
                    void t(StringBuilder b) { int n = b.length(); b.append("x"); b.charAt(n); }
                    void u() { int[] a = new int[2]; if (a.length > 2) a[2] = 1; if (a.length == 0) a[0] = 1; else a[1] = 1; }
                    void v(int[] a, int i) { if (i >= a.length) return; a[i] = 1; }
                    void w(int[] a) { byte b = (byte) a.length; a[b] = 1; short s = 1; a[s] = 1; a[(int) 3L] = 1; long n = a.length; a[(int) (n % 7)] = 1; }
                    void x(int[] a, int k) { int n = a.length + k; a[n] = 1; int m = k + 1; if (m < 0) return; a[m] = 1; }
                    void y() { int n = shared.length; shared[n - 1] = 1; if (n == 3) shared[3] = 1; }
                    void z(List<Integer> l, Integer o) { l.remove(o); l.remove(Integer.valueOf(-1)); List.of(new String[] {"a", "b", "c"}).get(2); String[] a = {"a", "b", "c"}; Arrays.asList(a).get(2); List.of(a).get(2); }
                    void aa() { List<String> l = new ArrayList<>(List.of("a", "b")); l.get(1); l.remove(0); l.add(1, "c"); l.get(1); }
                    void ab(int[] a, boolean b) { int i = 0; while (i < a.length && a[i] != 3) i++; a[i] = 1; int j = b ? a.length : 0; a[j] = 1; }
                    void ac(List<String> l) { int n = l.size(); try { l.add(""); } finally { l.get(n); } }
                    void ad(int[] a, int n) { int[] b = new int[n]; n--; b[n] = 1; n = 7; b[n] = 1; }
                    void ae(int[] a) { int i = 0; for (int x : a) { if (i == a.length) i = 0; a[i++] = x; } }
                    void af(String s) { String t = s; int n = s.length(); s = s + "x"; s.charAt(n); }
                }""");
    }

    @Test
    void loopsThatGoOneTooFar() throws IOException {
        assertEquals(
                List.of(
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "The call to 'get' fails in the last round of the loop: the index is the size of 'l'",
                        "The call to 'charAt' fails in the last round of the loop: the index is the length of 's'",
                        "Array index is out of bounds in the last round of the loop: the index is 3, and the length is "
                                + "3",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is 3, and the length is "
                                + "3",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "The call to 'get' fails in the last round of the loop: the index is the size of 'l'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of "
                                + "'fixed'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'",
                        "Array index is out of bounds in the last round of the loop: the index is the length of 'a'"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            final int[] fixed; Use(int[] f) { fixed = f; }
                            void a(int[] a) { for (int i = 0; i <= a.length; i++) »a[i] = 1; }
                            void b(List<String> l) { for (int i = 0; i <= l.size(); i++) System.out.println(»l.get(i)); }
                            void c(String s) { int n = 0; for (int i = 0; s.length() >= i; ++i) if (»s.charAt(i) == 'x') n++; }
                            void d() { int[] a = new int[3]; for (int i = 0; i <= 3; i++) »a[i] = i; }
                            void e(int n) { int[] a = new int[n]; for (int i = 0; i <= n; i++) »a[i] = i; }
                            void f() { int[] a = new int[3]; for (int i = 0; i < 4; i += 1) »a[i] = i; }
                            void g(int[] a, boolean b) { for (int i = 0; i <= a.length; i++) { if (b) System.out.println(); int k = »a[i]; if (k == 1) continue; use(k); } }
                            void h(int[] a) { int n = a.length; for (int i = 1; i <= n; i++) { use(a[i - 1]); use(»a[i]); } } void use(int n) {}
                            void i(List<String> l) { List<String> out = new ArrayList<>(); for (int i = 0; i <= l.size(); i++) out.add(»l.get(i)); }
                            void j(int[][] a) { for (int i = 0; i <= a.length; i++) for (int j = 0; j < »a[i].length; j++) a[i][j] = 1; }
                            void k(int[][] b) { for (int[] a : b) for (int i = 0; i <= a.length; i++) »a[i] = 1; }
                            void l(int[] a) { for (int i = a.length; i >= 0; i--) »a[i] = 1; }
                            void m() { for (int i = 0; i <= fixed.length; i++) { use(1); use(»fixed[i]); } }
                            void n(int[] a) { for (int i = 0; i <= a.length; i++) { switch (i) { case 1: break; default: } for (;;) { break; } »a[i] = 1; } }
                            void o(int[] a, boolean b) { for (int i = 0; i <= a.length; i++) { if (b) { use(»a[i]); } else { »a[i] = 2; } } }
                            void p(int[] a) { if (a.length > 0) use(a[0]); for (int i = 1; i <= a.length; i++) use(»a[i]); }
                        }""")
        );
    }

    @Test
    void otherLoopsThatGoOneTooFar() throws IOException {
        marked("DataFlowIssue", "correctness", """
                class Use {
                    void a(int[] a) { int i = 0; while (i <= a.length) { »a[i] = 1; i++; } }
                    void b(List<String> l) { int i = 0; do { System.out.println(»l.get(i)); i += 1; } while (i <= l.size()); }
                    int c(int[] a) { int n = 0, i = 0; while (i <= a.length) n += »a[i++]; return n; }
                    void d(int[] a, boolean b) { int i = 0; while (i <= a.length) { use(»a[i]); if (b) i++; } }
                    void e(int[] a) { int i = 0; while (i < a.length) { a[i] = 1; i++; } i = 0; while (i <= a.length) { if (a[i] == 1) break; i++; } }
                    void f(int[] a) { int i = 0; while (i <= a.length) { use(a[i]); i++; i++; } i = 0; while (i <= a.length) { use(a[i]); i += 2; } }
                    void g(int[] a) { int i = 0; while (i <= a.length) { use(a[i]); for (int k = 0; k < 2; k++) i++; } }
                    void h(int[] a) { int i = 0; while (i <= a.length) { i++; if (i > a.length) continue; use(a[i - 1]); } i = 0; while (i <= a.length) { use(a[i]); i = i * 2; } }
                    void i(int[] a) { int i = 0; while (i < a.length) { i++; use(a[i - 1]); } int j = -1; while (j <= a.length) { j++; if (j < a.length) use(a[j]); } }
                    void j(List<String> l) { int i = 0; while (i <= l.size()) { l.remove(i); i++; } }
                    void use(int n) {}
                }""");
    }

    @Test
    void rowsKeepTheirLengths() throws IOException {
        marked("DataFlowIssue", "correctness", """
                class Use {
                    void a() { int[][] a = new int[3][4]; for (int i = 0; i < 3; i++) a[i][0] = i; use(1); »a[0][4] = 1; a[0][3] = 1; }
                    void b() { int[][] a = new int[3][4]; use(1); for (int i = 0; i < a.length; i++) for (int j = 0; j <= 4; j++) »a[i][j] = 1; }
                    void c() { int[][] a = new int[3][4]; use(1); a[0] = new int[9]; use(1); a[0][5] = 1; }
                    void d() { int[][] a = new int[3][4]; int[][] b = a; use(1); b[0] = new int[9]; a[0][5] = 1; }
                    void e() { int[][] a = new int[3][4]; widen(a); a[0][5] = 1; } void widen(int[][] a) { a[0] = new int[9]; }
                    void f() { int[][] a = new int[3][4]; Runnable r = () -> a[0] = new int[9]; r.run(); a[0][5] = 1; }
                    void use(int n) {}
                }""");
    }

    @Test
    void whatStringsContain() throws IOException {
        marked(
                "ConstantValue",
                "suspicious",
                """
                        class Use {
                            static final String NAME = "a", NONE = "";
                            void a(String s) { if (s.equals("a")) {} else if (s.equals("b")) {} else if (»s.equals("a")) {} else if ("c".equals(s)) {} else if (»"c".equals(s)) {} }
                            void b(String s) { if (s.equals("ab")) { if (»s.isEmpty()) {} if (»s.startsWith("a")) {} if (»s.contains("x")) {} if (s.length() > 0) {} } }
                            void c(boolean b) { String s = b ? "x" : "y"; if (s.equals("x")) {} if (»s.equals("z")) {} if (»s.isBlank()) {} s = other(); if (s.equals("z")) {} }
                            void d(String s) { if (s.isEmpty()) return; if (»s.isEmpty()) {} if (»s.equals("")) {} if (s.isBlank()) {} s += "a"; if (s.isEmpty()) {} }
                            void e(String s) { switch (s) { case "a": if (»s.equals("a")) {} break; case "b": case "c": if (s.equals("b")) {} if (»s.equals("a")) {} break; default: if (»s.equals("b")) {} if (s.equals("d")) {} } }
                            void f(String s) { switch (s) { case "a" -> { return; } case "b" -> {} } if (»s.equals("a")) {} if (s.equals("b")) {} }
                            void g(List<String> l) { String s = ""; for (String t : l) { if (s.isEmpty()) {} s = s + t; } if (s.isEmpty()) {} String sep = ""; for (String t : l) { if (sep.isEmpty()) {} sep = ","; } if (»sep.equals("x")) {} }
                            void h() { if (NONE.isEmpty()) {} if (NAME.equals("a")) {} String s = NAME; if (»s.equals("a")) {} }
                            void i(String s) { if ("a".equals(s)) { if (»s != null) {} } else { if (s == null) {} if (»"a".equals(s)) {} } }
                            void j(String s) { if (Objects.equals(s, "a")) { if (»s.equals("b")) {} } else if (»Objects.equals(s, "a")) {} }
                            void k(String s, String t) { if (s.equals(t)) {} else if (s.equals(t)) {} if (s.equals("a") && t.equals("b") && »s.equals(t)) {} }
                            void l(String s) { if (s.equals("a")) { if (s.equalsIgnoreCase("B")) {} } if (s.startsWith("a")) { if (s.startsWith("a")) {} if (s.equals("b")) {} } }
                            void m(Object o, String s) { if (o.equals("a")) {} else if (o.equals("a")) {} boolean b = s.equals("a"); if (b) {} if (s.equals("a")) {} }
                            void n(String s, String t) { if (s == null || s.equals("a")) { if ("a".equals(s)) {} } if (Objects.equals(s, t)) {} if ("a".equals(s) || t == null) { if (Objects.equals(s, t)) {} } }
                            String other() { return ""; }
                        }""".replace("if (s.equalsIgnoreCase(\"B\"))", "if (»s.equalsIgnoreCase(\"B\"))")
        );
    }

    @Test
    void fieldsThatACallLeavesAlone() throws IOException {
        marked("ConstantValue", "suspicious", """
                class Use {
                    int n; Object o; volatile int v; static int all; List<String> l = new ArrayList<>();
                    void a() { n = 1; quiet(); if (»n == 1) {} changes(); if (n == 1) {} n = 1; deep(3); if (n == 1) {} }
                    private void quiet() { o = null; l.add("a"); System.out.println("x"); helper(2); } private static int helper(int k) { all = k; return k > 0 ? helper(k - 1) : 0; }
                    private void changes() { n++; } private void deep(int k) { if (k > 0) deep(k - 1); else changes(); }
                    void b() { n = 1; o = new Object(); quiet(); if (o == null) {} if (»n == 1) {} open(); if (n == 1) {} } void open() {}
                    void c(Runnable r) { n = 1; runs(r); if (n == 1) {} n = 1; unlock(); if (n == 1) {} n = 1; all(); if (n == 1) {} } private void runs(Runnable r) { r.run(); }
                    private void unlock() { synchronized (this) { o = null; } } private void all() { l.forEach(x -> n++); }
                    void d() { all = 1; quiet(); if (all == 1) {} v = 1; quiet(); if (v == 1) {} }
                    void e() { n = 1; new Quiet(2); if (»n == 1) {} new Loud(this); if (n == 1) {} }
                    static final class Quiet { final int k; Quiet(int k) { this.k = k; } } static final class Loud { Loud(Use u) { u.n = 2; } }
                    void f() { l = new ArrayList<>(); quiet(); if (l.isEmpty()) {} n = 1; fails(); if (»n == 1) {} } private void fails() { if (all > 3) throw new IllegalStateException("a" + all); }
                }""");
        marked("DataFlowIssue", "correctness", """
                class Use {
                    String s; int n; void a() { s = null; quiet(); »s.trim(); } private void quiet() { n++; }
                    void b() { s = null; sets(); s.trim(); } private void sets() { s = "a"; }
                }""");
    }

    @Test
    void numbersComparedAfterOneChanged() throws IOException {
        marked(
                "ConstantValue",
                "suspicious",
                """
                        class Use {
                            void a(int i, int b) { if (i < b) { i++; if (»i > b) {} if (i == b) {} i++; if (i > b) {} } }
                            void b(int i, int b) { if (i > b) { i--; if (»i < b) {} if (i == b) {} } if (i >= b) { i++; if (i > b) {} } }
                            void c(int i, int b) { if (i >= b && i < 100) { i += 2; if (»i > b) {} i -= 1; if (»i >= b) {} i = i - 1; if (i >= b) {} } }
                            void d(int i, int n) { while (i < n) { i++; if (»i <= n) {} } }
                            void e(int i, int b) { if (b > i) { i = i + 1; if (»b >= i) {} b++; if (b >= i) {} } }
                            void f(int i, int b) { if (b < 5 && b > i) { b++; if (»b - 0 > i || b > i) {} } }
                            void g(int i, int b) { if (i < b) { i *= 2; if (i > b) {} } if (i < b) { i += b; if (i > b) {} } }
                            void h(int i, long b) { if (i < b) { i++; if (i > b) {} } }
                        }""".replace("»b - 0 > i || b > i", "»b > i")
        );
    }

    @Test
    void loopsThatEndInTime() throws IOException {
        marked("DataFlowIssue", "correctness", """
                class Use {
                    int[] all; List<String> list;
                    void a(int[] a) { for (int i = 0; i <= a.length; i++) if (i < a.length && a[i] == 1) use(i); }
                    void b(int[] a) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) break; } }
                    int c(int[] a) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) return i; } return -1; }
                    void d(int[] a) { for (int i = 0; i <= a.length; i++) { if (i == a.length) continue; a[i] = 1; } }
                    void e(int[] a) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) throw new IllegalStateException(); } }
                    void f(int[] a) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) i++; } }
                    void g(int[] a) { for (int i = 0; i <= a.length; i += 2) a[i] = 1; }
                    void h(int[] a) { for (int i = 1; i <= a.length; i++) a[i - 1] = 1; for (int i = 0; i < a.length; i++) a[i] = 1; }
                    void i(int[] a) { for (int i = 0; i <= a.length; i++) { a = Arrays.copyOf(a, i + 2); a[i] = 1; } }
                    void j(int[] a, boolean b) { for (int i = 0; i <= a.length; i++) { if (b) a[i] = 1; } for (int i = 0; i <= a.length; i++) { int x = i == a.length ? 0 : a[i]; } }
                    void k(List<String> l) { for (int i = 0; i <= l.size(); i++) l.remove(i); for (int i = 0; i <= l.size(); i++) take(l.get(i)); }
                    void take(String s) { list.remove(s); }
                    void l() { for (int i = 0; i <= all.length; i++) { all[i] = 1; shrink(); } } void shrink() { all = new int[0]; }
                    void m(int[] a) { outer: for (;;) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) break outer; } } }
                    void n(int[] a) { for (int i = 0; i <= a.length; i++) { try { a[i] = 1; } catch (RuntimeException e) {} } }
                    void o(int[] a) { try { for (int i = 0; i <= a.length; i++) a[i] = 1; } catch (ArrayIndexOutOfBoundsException e) {} }
                    void p(int[] a) { for (int i = 0; i <= a.length; i++) { if (a[i] == 1) fail(); } } static void fail() { throw new IllegalStateException(); }
                    void q(int[] a, int n) { for (int i = 0; i <= n; i++) a[i] = 1; int[] b = new int[n + 1]; for (int i = 0; i <= n; i++) b[i] = 1; }
                    void r(int[] a) { for (byte i = 0; i <= a.length; i++) a[i] = 1; for (int i = 0; i <= a.length && a[i] != 0; i++) a[i] = 1; }
                    void s() { int[] a = new int[3]; for (int i = 5; i < 4; i++) a[i] = 1; for (int i = 0; i < 3; i++) a[i] = 1; }
                    void t(int[] a, int[] b) { for (int i = 0; i <= a.length; i++) b[i] = 1; }
                    void u(int[] a) { for (int i = 0; i <= a.length; i++) for (int j = i; j < a.length; j++) a[j] = a[i]; }
                    void v(List<String> l, List<String> out) { for (int i = 0; i <= l.size(); i++) out.add(l.get(i)); }
                    void w(List<String> l) { List<String> out = l; for (int i = 0; i <= l.size(); i++) out.add(l.get(i)); }
                    void x(int[] a) { for (int i = 0; i <= a.length; i++) { int j = i; Runnable r = () -> use(a[j]); } }
                    void y(int[] a) { for (int i = 0; i <= a.length; i++) { while (true) { if (i == 3) break; } if (i > 2) use(a[0]); } }
                    void z(int n) { int[] a = new int[n]; n++; for (int i = 0; i < n; i++) a[i] = 1; for (int i = 0; i <= n; i++) use(i); }
                    void use(int n) {}
                }""");
    }

    @Test
    void lengthsMakeNoConditionConstant() throws IOException {
        marked("ConstantValue", "suspicious", """
                class Use {
                    void a(int[] a) { for (int i = 0; i < a.length; i++) { if (i < a.length) {} if (i < a.length - 1) {} if (»i >= 0) {} } if (»a.length < 0) {} }
                    void b() { String[] a = {"a"}; if (a.length > 1) {} if (a.length == 1) {} int n = a.length; if (n > 3) {} if (»n == a.length) {} for (int i = 0; i < a.length; i++) if (i == 0) {} }
                    void c(List<String> l) { int n = l.size(); if (l.size() == n) {} if (l.isEmpty()) { if (l.size() > 0) {} } }
                    void d() { String s = ""; if (»s.isEmpty()) {} if (s.length() > 0) {} boolean any = false; int[] a = new int[0]; if (a.length > 0) any = true; if (any) {} }
                    void e(int[] a, int i) { if (i >= a.length) { if (i < a.length) {} if (i == a.length) {} } int n = a.length + i; if (n < a.length) {} }
                    int[] all; static final String NAME = "a";
                    void f() { if (all.length > 0) {} else if (»all.length <= 0) {} }
                    void g(String s) { if (s == null) s = NAME; if (s != null) {} if (NAME != null) {} }
                }""");
    }

    @Test
    void loopsWithUnnamedVariables() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> marked("ConstantValue", "suspicious", """
                class Use {
                    int n;
                    void a(List<String> l) { n = 1; for (String _ : l) System.out.println(); if (n == 2) {} }
                }"""));
    }

    @Test
    void objectsInTheWrongState() throws IOException {
        assertEquals(
                List.of(
                        "The call to 'add' always fails: the collection is unmodifiable",
                        "The call to 'put' always fails: the collection is unmodifiable",
                        "The call to 'remove' always fails: the collection is unmodifiable",
                        "The call to 'add' always fails: nothing can be added to the collection",
                        "The call to 'getFirst' always fails: the collection is empty",
                        "The call to 'getFirst' always fails: the collection is empty",
                        "The call to 'next' always fails: the iterator has no more elements",
                        "The call to 'get' always fails: the Optional is empty",
                        "The call to 'orElseThrow' always fails: the Optional is empty",
                        "The call to 'read' always fails: it was closed before",
                        "The call to 'readLine' always fails: it was closed before"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            void a() { List<String> l = List.of("a"); l.size(); »l.add("b"); }
                            void b(Map<String, String> m) { Map<String, String> c = Map.copyOf(m); m.put("a", "b"); »c.put("a", "b"); }
                            void c(List<String> l) { List<String> m = l.stream().toList(); »m.remove("a"); }
                            void d() { List<String> l = Arrays.asList("a"); l.set(0, "b"); »l.add("c"); }
                            void e(List<String> l) { if (l.isEmpty()) »l.getFirst(); l.getFirst(); }
                            void f() { List<String> l = new ArrayList<>(); »l.getFirst(); }
                            void g(Iterator<String> i) { while (i.hasNext()) i.next(); if (!i.hasNext()) »i.next(); }
                            void h(Optional<String> o) { if (o.isEmpty()) { System.out.println(); »o.get(); } }
                            void i(Optional<String> o) { if (!o.isPresent()) »o.orElseThrow(); o.orElseThrow(); }
                            void j(java.io.FileReader r) throws java.io.IOException { r.read(); r.close(); r.close(); »r.read(); }
                            void k(java.io.BufferedReader r) throws java.io.IOException { try (r) { r.readLine(); } »r.readLine(); }
                            void l() { List<String> l = new ArrayList<>(); l.add("a"); l.getFirst(); l.clear(); fill(l); l.getFirst(); }
                            void m(List<String> in) { List<String> l = new ArrayList<>(); for (String s : in) l.add(s); l.getFirst(); }
                            void n(List<String> in) { List<String> l = new ArrayList<>(); in.forEach(s -> l.add(s)); l.getFirst(); }
                            void o(List<String> l) { if (l.isEmpty()) l.add("a"); l.getFirst(); if (l.isEmpty()) l = List.of("b"); l.getFirst(); }
                            void p(boolean b) { List<String> l = List.of(); if (b) l = new ArrayList<>(); l.add("a"); }
                            void q() { List<String> l = new ArrayList<>() {{ add("a"); }}; l.getFirst(); }
                            void r(java.io.StringReader r) throws java.io.IOException { java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); o.close(); o.write(1); }
                            void s() { try { List.of().add(null); } catch (UnsupportedOperationException e) {} }
                            void fill(List<String> l) { l.add("a"); }
                        }""")
        );
    }

    @Test
    void optionalsThatNothingChecked() throws IOException {
        assertEquals(
                List.of(
                        "'get()' without a check that the Optional has a value",
                        "'getAsInt()' without a check that the Optional has a value",
                        "'get()' without a check that the Optional has a value"
                ),
                marked("OptionalGetWithoutIsPresent", "correctness", """
                        class Use {
                            Optional<String> name() { return Optional.empty(); }
                            void a(Optional<String> o) { »o.get(); o.get(); }
                            void b(OptionalInt o) { »o.getAsInt(); }
                            void c(Optional<String> o) { if (o.isPresent()) o.get(); if (o.isEmpty()) return; o.get(); }
                            void d(Optional<String> o) { String s = o.isPresent() ? o.get() : ""; boolean b = o.isPresent() && o.get().isEmpty(); }
                            void e() { if (name().isPresent()) name().get(); if (!name().isPresent()) return; System.out.println(); name().get(); }
                            void f(List<Optional<String>> l) { l.stream().filter(o -> o.isPresent()).map(o -> o.get()).toList(); }
                            void g(Optional<String> o) { assertTrue(o.isPresent()); o.get(); o.orElseThrow(); } static void assertTrue(boolean b) {}
                            void h(Optional<String> o) { while (!o.isPresent()) o = name(); o.get(); Optional.of("a").get(); }
                            void i(Optional<String> o, Optional<String> p) { if (o.isPresent()) »p.get(); }
                        }""")
        );
    }

    @Test
    void whatTheJdkMayReturnNullFor() throws IOException {
        String source = """
                class Use {
                    void a(java.io.File f) { for (java.io.File x : »f.listFiles()) {} if (f.list() != null) f.list().clone(); }
                    void b(Class<?> c) throws Exception { »c.getResourceAsStream("a").read(); }
                    void c() { »System.getProperty("a").trim(); System.getProperty("os.name").trim(); System.getProperty("java.io.tmpdir").trim(); }
                    void d(Map<String, String> m, Deque<String> q) { m.get("a").trim(); q.peek().trim(); }
                }""";
        nullability(source);
        String text =
                "package q; import java.util.*; class Use { void a(Map<String, String> m, Deque<String> q, String k) "
                        + "{\n m.get(k).trim();\n"
                        + " if (m.containsKey(\"b\")) m.get(\"b\").trim();\n if (!q.isEmpty()) q.peek().trim();\n "
                        + "q.poll().trim();\n if (m.get(\"c\") != null) m.get(\"c\").trim(); } }";
        write("q/Use.java", text);
        Registry registry = Registry.builtins();
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        String config =
                "{\"linter\": {\"rules\": {\"correctness\": {\"Nullability\": {\"level\": \"warn\", \"options\": "
                        + "{\"lookups\": true}}}}}}";
        Engine engine = new Engine(
                project,
                Config.of(dir, Json.object(config, "test"), registry.rules),
                registry,
                true,
                w -> {
                }
        );
        assertEquals(
                List.of(2, 5),
                engine.run("q/Use.java", text, Engine.Mode.CHECK)
                        .findings()
                        .stream()
                        .filter(f -> f.rule().equals("Nullability"))
                        .map(Finding::line)
                        .toList()
        );
    }

    @Test
    void numbersAndBooleansWithAKnownOutcome() throws IOException {
        marked("ConstantValue", "suspicious", """
                class Use {
                    static final int LEVEL = 3; static final boolean DEBUG = false;
                    void a(int n) { if (n < 3) { if (»n > 5) {} if (n > 1) {} } if (n >= 3 && »n > 2) {} }
                    void b() { if (LEVEL > 2) {} if (DEBUG) {} final boolean on = true; if (on) {} }
                    void c(boolean b) { boolean ok = false; if (b) ok = true; if (ok) {} boolean no = false; if (»no) {} }
                    void d() { for (int i = 0; i < 3; i++) { if (»i >= 0) {} if (i > 0) {} } int n = 0; while (n < 3) n++; if (»n < 3) {} }
                    void e(List<String> l) { boolean first = true; for (String s : l) { if (first) {} first = false; } if (first) {} }
                    void f(char c, byte b) { if (»c >= 0) {} if (»b > 200) {} if (b > 100) {} }
                    void g(int n, int m) { if (n == m) {} if (n == 1 && m == 2 && »n == m) {} }
                    int count; void h() { count = 0; i(); if (count > 0) {} } void i() { count++; }
                }""");
    }

    @Test
    void numbersComparedWithEachOther() throws IOException {
        marked(
                "ConstantValue",
                "suspicious",
                """
                        class Use {
                            void a(int n, int m) { if (n < m) { if (»m > n) {} if (»n == m) {} if (»n >= m) {} } else if (n > m) {} else if (»n == m) {} }
                            void b(int n, int m) { if (n >= m) { if (n == m) {} if (m > 1) {} n++; if (n > m) {} } }
                            void c(double x, double y) { if (!(x < y)) { if (x >= y) {} } }
                            void d(int n) { int m = n; if (»m == n) {} m = other(); if (m == n) {} }
                            void e(long n, int m) { if (n <= m && n != m) { if (»n < m) {} } }
                            void f(Integer n, Integer m) { if (n == m) {} else if (n.equals(m)) {} if (n < m) {} else if (n >= m) {} }
                            int size; void g(int n) { if (size < n) { if (size < n) {} } } int other() { return 1; }
                        }""".replace("else if (n >= m) {} }\n    int size", "else if (»n >= m) {} }\n    int size")
        );
    }

    @Test
    void numbersThatAreCalculated() throws IOException {
        marked("ConstantValue", "suspicious", """
                class Use {
                    void a(int n) { if (n > 0 && n < 10) { int k = n + 1; if (»k > 1) {} if (k == 2) {} if (»n * 2 > 18) {} if (n - 5 > 0) {} } }
                    void b(int n) { int k = n + 1; if (k > n) {} int r = n % 4; if (»r > 3) {} if (r < 0) {} int m = n & 7; if (»m < 0) {} }
                    void c(int n) { if (n > 5) { n++; if (n > 6) {} n = 3; n += 4; if (»n == 7) {} n--; if (»n == 7) {} } }
                    void d() { byte b = 100; b += 100; if (b > 0) {} int k = Integer.MAX_VALUE; k++; if (k > 0) {} }
                    void e(int[] all, List<String> l, String s) { if (»all.length < 0) {} if (»l.size() >= 0) {} if (»s.indexOf("a") < -1) {} if (s.length() > 0) {} }
                    void f(int n) { int i = 0; int j = i++; if (»j == 0) {} if (»i == 1) {} int k = ++i; if (»k == 2) {} char c = 'a'; c++; if (»c == 'b') {} }
                }""");
    }

    @Test
    void variablesThatLoopsAssign() throws IOException {
        assertEquals(
                List.of(
                        "'trim' of 'found' may produce 'NullPointerException': it is null on a path to here",
                        "'trim' of 'found' may produce 'NullPointerException': it is null on a path to here"
                ),
                nullability("""
                        class Use {
                            void a(List<String> l) { String found = null; for (String s : l) if (s.isEmpty()) found = s; »found.trim(); }
                            void l(java.io.File file, List<String> l) { for (String s : l) { java.io.File f = s.isEmpty() ? file : file.getParentFile(); if (f != null) f.exists(); } }
                            void m() { String s = null; for (int i = 0; i < 3; i++) { try { s = Lib.orEmpty(""); break; } catch (RuntimeException e) { if (i == 2) throw e; } } s.trim(); }
                            void k(List<String> l, int n) { String found = null; for (int i = 0; i < n; i++) if (i > 5) found = l.get(i); »found.trim(); }
                            void b(List<String> l) { String last = null; for (String s : l) { if (last != null) last.trim(); last = s + "a"; } if (last != null) last.trim(); }
                            void c(List<String> l) { String last = null; boolean first = true; for (String s : l) { if (!first) last.trim(); last = "a"; first = false; } }
                            void d() { String s = null; int i = 0; while (i < 3) { if (i > 0) s.trim(); s = "a"; i++; } }
                            void e(Iterator<String> i) { String s = null; do { s = "a"; } while (i.hasNext()); s.trim(); }
                            void f() { String s = null; for (;;) { if (s != null) break; s = Lib.orEmpty(s); } s.trim(); }
                            void g(int n) { String s = null; for (int i = 0; i < n; i++) { if (i == 5) continue; s = ""; } if (s != null) s.trim(); }
                            void h(List<String> l) { if (l.isEmpty()) return; String last = null; for (String s : l) last = s; last.trim(); }
                            void i(List<String> l) { String most = null; for (String s : l) if (most == null || s.length() > most.length()) most = s; most.trim(); }
                            void j(java.io.File file) { for (java.io.File f = file; f != null; f = f.getParentFile()) if (f.exists()) return; file.exists(); }
                        }""")
        );
        marked("ConstantValue", "suspicious", """
                class Use {
                    void a(List<String> l) { String s = ""; for (String t : l) { s = s + t; if (»s == null) {} } if (»s != null) {} }
                    void b(int n) { boolean done = false; while (n > 0) { n--; if (done) {} done = true; } if (done) {} }
                    void c(List<String> l) { int n = 0; for (String s : l) { if (n == 0) {} n = 1; } if (n > 0) {} if (»n > 1) {} }
                    void d() { for (int i = 0; i < 10; i++) for (int j = i; j < 10; j++) { if (»j < 0) {} } }
                    void e() { int k = 0; while (true) { if (k == 1000) break; k++; } if (»k == 1000) {} }
                    void f(List<String> l) { boolean a = false, b = false; for (String s : l) { if (s.isEmpty()) a = true; else if (a) b = true; if (a && b) {} } }
                }""");
    }

    @Test
    void variablesThatTryBlocksAssign() throws IOException {
        nullability("""
                class Use {
                    void a() { java.io.StringReader r = null; try { r = new java.io.StringReader(""); r.read(); } catch (java.io.IOException e) { »r.close(); } finally { if (r != null) r.close(); } }
                    void b() { java.io.StringReader r = null; try { r = new java.io.StringReader(""); } finally { »r.close(); } }
                    void c() { String s = "a"; try { s = "b"; System.out.println(); } catch (RuntimeException e) { s.trim(); } }
                    void d() { String s; try { s = "b"; System.out.println(); } catch (RuntimeException e) { s = null; } if (s != null) s.trim(); }
                    void e() { String s = null; try { for (int i = 0; i < 2; i++) s = "a"; } catch (RuntimeException e) { if (s == null) return; } s.trim(); }
                    void f() { String s = ""; Runnable r = () -> { String t = null; }; try { r.run(); } catch (RuntimeException e) { s.trim(); } }
                }""");
        marked("ConstantValue", "suspicious", """
                class Use {
                    void a() { boolean ok = false; try { System.out.println(); ok = true; } finally { if (!ok) {} } if (»ok) {} }
                    void b() { int n = 0; try { n = 1; System.out.println(); n = 2; } catch (RuntimeException e) { if (n == 1) {} if (»n == 3) {} } }
                    void c() { boolean ok = false; try { try { System.out.println(); } finally { ok = true; } } catch (RuntimeException e) { if (ok) {} } }
                    void d() { String s = null; try { s = ""; } catch (RuntimeException e) { throw e; } if (»s == null) {} }
                }""");
    }

    @Test
    void equalsIsFalseForNull() throws IOException {
        nullability("""
                class Use {
                    void a(@Nullable String s) { if ("a".equals(s)) s.trim(); if ("a".equalsIgnoreCase(s)) s.trim(); if (!"a".equals(s)) »s.trim(); }
                    void b(@Nullable Object o, Use u) { if (u.equals(o)) o.hashCode(); if (Objects.equals(o, "")) o.hashCode(); }
                    void c(@Nullable String s, String t) { if (t.equals(s) && s.isEmpty()) {} if (Objects.equals(s, t)) t.trim(); }
                }""");
    }

    @Test
    void numbersOutsideTheirRange() throws IOException {
        assertEquals(
                List.of(
                        "The value 0 is outside the range of parameter 'n', at least 1",
                        "'n' is less than 0, outside the range of parameter 'n', at least 1",
                        "'n' is 0, outside the range of the result of 'c', at least 1",
                        "@PositiveOrZero allows 'n' to be 0, but the method throws if it is less than 1"
                ),
                marked("UnsatisfiedRange", "correctness", """
                        class Use {
                            void a(@index.Positive int n) { a(»0); a(1); }
                            void b(int n) { a(n); if (n < 0) a(»n); if (n < 5) a(n); }
                            @index.Positive int c(int n) { if (n == 0) return »n; return n; }
                            void d(»@index.PositiveOrZero int n) { if (n <= 0) throw new IllegalArgumentException(); }
                            void e(@index.Positive int n) { if (n <= 0) throw new IllegalArgumentException(); }
                        }""")
        );
    }

    @Test
    void nonNullFieldsThatNothingInitializes() throws IOException {
        assertEquals(
                List.of(
                        "'a' is not @Nullable in @NotNullByDefault code, but is never initialized",
                        "'b' is not @Nullable in @NotNullByDefault code, but a constructor does not initialize it",
                        "'x' is annotated as @NotNull, but is never initialized"
                ),
                marked("NotNullFieldNotInitialized", "correctness", """
                        class Use {
                            @NotNullByDefault static class A { »String a; String b = ""; @Nullable String c; int d; static String e; @Deprecated String f = ""; @Mock String g; @interface Mock {} }
                            @NotNullByDefault static class B { String a; »String b; B(int n) { a = ""; } B() { this(1); } B(String s) { a = s; b = s; } }
                            @NotNullByDefault static class C { String a; String b; String c; { a = ""; } C() { init(); this.c = ""; } void init() { b = ""; } }
                            @NotNullByDefault static class D extends Thread { String a; String b; @Override public void run() { a = ""; } D() { fill(this); } static void fill(D d) { d.b = ""; } }
                            static class E { String s; »@NotNull String x; }
                            @NotNullByDefault record F(String s) {} @NotNullByDefault interface G { String S = ""; }
                        }""")
        );
    }

    @Test
    void methodsThatChangeWhatTheirContractRulesOut() throws IOException {
        assertEquals(
                List.of(
                        "The contract says that the method is pure, but it changes 'n'",
                        "The contract says that the method is pure, but it changes 'all'",
                        "The contract says that the method is pure, but it changes 'a[0]'",
                        "The contract says that the method only changes this, but it changes 'a[0]'",
                        "The contract says that the method is pure, but it changes 'n'"
                ),
                marked("Contract", "correctness", """
                        class Use {
                            int n; static int all; private int hash; int[] own = {1};
                            @Contract(pure = true) int a() { return »n++; }
                            @Contract(pure = true) int b() { »all = 1; int k = 0; k++; return k; }
                            @Contract(pure = true) int c(int[] a) { »a[0] = 1; int[] b = new int[1]; b[0] = 1; return b[0]; }
                            @Contract(mutates = "this") void d(int[] a) { n = 1; own[0] = 2; »a[0] = 1; }
                            @Contract(mutates = "param1") void e(int[] a) { a[0] = 1; }
                            @Contract(pure = true) int f() { if (hash == 0) hash = 5; return hash; }
                            @Contract(pure = true) Use() { n = 1; }
                            @Contract(pure = true) int g(Use u) { u = new Use(); u.n = 1; return u.n; }
                            static class Sub extends Use { @Override int a() { return »n = 2; } }
                        }""")
        );
    }

    @Test
    void contractsThatCanBeWritten() throws IOException {
        String body = """
                public final class Use {
                    »public static String a(String s) { if (s == null) throw new IllegalArgumentException(); return s.trim(); }
                    »static boolean b(Object o) { return o == null; }
                    private static boolean c(Object o) { return o == null; }
                    »@Contract("null -> true") static boolean d(Object o) { return o == null; }
                    »static @NotNull String e(String s) { return ""; }
                    »static int f(int n) { return n; }
                    private int n; private volatile int v;
                    »int g() { return n; }
                    »Use h() { n++; return this; }
                    »static Object i(Object o) { return new Object(); }
                    »static List<String> j(String s) { System.out.println(s); return new ArrayList<>(); }
                    int k() { return v; }
                    int l() { return n++; }
                    synchronized int m() { return n; }
                    int n() { try (Res r = new Res()) { return n; } }
                    void o() {}
                    static int p(int n) { return Integer.parseInt("" + n); }
                    static int q(int n) { if (n < 0) throw new IllegalArgumentException(); return n; }
                    static final class Res implements AutoCloseable { public void close() { System.out.println(); } }
                    record Point(int x, int y) { »int sum() { return x + y; } }
                }
                class Open { int a() { return 1; } }""";
        assertEquals(
                Stream.of(
                                "@Contract(\"null -> fail; _ -> !null\")",
                                "@Contract(value = \"null -> true; !null -> false\", pure = true)",
                                null,
                                "@Contract(pure = true)",
                                "@Contract(pure = true)",
                                "@Contract(pure = true)",
                                "@Contract(\"-> this\")",
                                "@Contract(value = \"_ -> new\", pure = true)",
                                "@Contract(\"_ -> new\")",
                                "@Contract(pure = true)"
                        )
                        .map(c -> c == null
                                ? "The contract can be completed to @Contract(value = \"null -> true; !null -> "
                                        + "false\", "
                                        + "pure = true), so that callers know it"
                                : "The contract can be written as " + c + ", so that callers know it")
                        .toList(),
                marked("MissingContract", "style", body)
        );
        String source =
                "package q;\n\nimport java.util.List;\n\nfinal class Use {\n    static boolean b(List<?> o) { return o "
                        + "== null; }\n}\n";
        assertEquals("""
                package q;

                import java.util.List;
                import org.jetbrains.annotations.Contract;

                final class Use {
                    @Contract(value = "null -> true; !null -> false", pure = true)
                    static boolean b(List<?> o) { return o == null; }
                }
                """, check(source, "MissingContract", "style").getFirst().fix().apply(source));
    }

    @Test
    void typesThatAreMissingBreakNoRule() throws IOException {
        String source = "package q; class Use { static gone.Key<String> k; void f(gone.Missing m) { m.get(k).b(); } }";
        assertEquals(List.of(), check(source, "InnerClassReferencedViaSubclass", "style"));
        assertEquals(List.of(), check(source, "StaticMethodReferencedViaSubclass", "style"));
    }

    @Test
    void collectionsThatCannotBeModified() throws IOException {
        List<String> found = marked("MissingUnmodifiable", "style", """
                final class Use {
                    private final List<String> copy; private final List<String> given; private List<String> cached;
                    private static final Map<String, String> MAP = new HashMap<>();
                    Use(List<String> l) { copy = List.copyOf(l); given = l; }
                    »List<String> copy() { return copy; }
                    List<String> given() { return given; }
                    »List<String> cached() { if (cached == null) cached = copy.stream().toList(); return cached; }
                    static <T> »Set<T> generic(T t) { return Set.of(t); }
                    public »java.util.List<String> qualified() { return List.of(); }
                    »Set<String> collect() { return copy.stream().collect(java.util.stream.Collectors.toUnmodifiableSet()); }
                    Set<String> modifiable() { return copy.stream().collect(java.util.stream.Collectors.toSet()); }
                    »Map<String, String> map() { return Collections.unmodifiableMap(MAP); }
                    »Set<String> keys() { return map().keySet(); }
                    »List<String> choose(int k) { return switch (k) { case 1 -> List.of(); case 2 -> { yield copy; } default -> null; }; }
                    »List<String> either(boolean b) { return b ? List.of() : Collections.unmodifiableList(given); }
                    List<String> mixed(boolean b) { if (b) return new ArrayList<>(); return List.of(); }
                    »List<String> own() { var out = new ArrayList<String>(); for (String s : copy) out.add(s); return Collections.unmodifiableList(out); }
                    »List<String> leaks() { var out = new ArrayList<String>(); copy.forEach(s -> out.add(s)); return Collections.unmodifiableList(out); }
                    »List<String> local(boolean b) { List<String> l; if (b) l = List.of(); else l = List.of("a"); return l; }
                    List<String> loop(List<List<String>> all) { for (List<String> l : all) { if (l.isEmpty()) l = List.of(); return l; } return List.of(); }
                    »List<String> again(int n) { return n == 0 ? List.of() : again(n - 1); }
                    List<String> none() { return null; }
                    List<String> fails() { throw new UnsupportedOperationException(); }
                    Object object() { return List.of(); }
                    private List<String> hidden() { return List.of(); }
                    @Unmodifiable List<String> said() { return List.of(); }
                    @UnmodifiableView List<String> less() { return List.of(); }
                    static class Open { List<String> any() { return List.of(); } final »List<String> fixed() { return List.of(); } }
                    interface I { default List<String> any() { return List.of(); } static »List<String> fixed() { return List.of(); } }
                }""");
        assertEquals(
                List.of("map", "keys", "either", "leaks"),
                found.stream()
                        .filter(m -> m.contains("@UnmodifiableView"))
                        .map(m -> m.split("'")[1])
                        .toList()
        );
    }

    @Test
    void unmodifiableIsWrittenBeforeTheType() throws IOException {
        String source = """
                package q;

                final class Use {
                    public static <T> java.util.List<T> of(T t) { return java.util.List.of(t); }
                }
                """;
        assertEquals("""
                package q;

                import org.jetbrains.annotations.Unmodifiable;

                final class Use {
                    public static <T> java.util.@Unmodifiable List<T> of(T t) { return java.util.List.of(t); }
                }
                """, check(source, "MissingUnmodifiable", "style").getFirst().fix().apply(source));
    }

    @Test
    void collectionsThatTakeNoNull() throws IOException {
        assertEquals(
                List.of(
                        "Argument 's' may be null, but an argument is never null in 'List.of()': it is null on a path "
                                + "to "
                                + "here",
                        "Argument 's' may be null, but an argument is never null in 'Map.of()': 's' is annotated as "
                                + "@Nullable",
                        "Argument 's' may be null, but an argument is never null in 'Set.of()': 's' is annotated as "
                                + "@Nullable"
                ),
                nullability("""
                        class Use {
                            void a(boolean b) { String s = b ? "a" : null; List.of(»s); s.trim(); }
                            void b(@Nullable String s) { Map.of("a", »s); }
                            void c(@Nullable String s) { Set.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", »s); }
                            void d(@Nullable String s) { Arrays.asList("a", s); if (s != null) List.of(s); }
                        }""")
        );
        assertEquals(
                List.of(
                        "Passing a value that is always null to 'List.of()', which throws for it",
                        "Passing a value that is always null to 'Map.ofEntries()', which throws for it"
                ),
                marked("DataFlowIssue", "correctness", """
                        class Use {
                            void a() { List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", »null); }
                            void b() { Map.ofEntries(Map.entry("a", "b"), »null); }
                            void c(String... all) { List.of(all); }
                        }""")
        );
    }

    @Test
    void equalsAndHashCodeArePureUnlessTheyShowOtherwise() throws IOException {
        String written = "The contract can be written as @Contract(%s), so that callers know it";
        assertEquals(
                List.of(
                        written.formatted("value = \"null -> false\", pure = true"),
                        written.formatted("pure = true"),
                        written.formatted("\"null -> false\""),
                        "The contract can be completed to @Contract(value = \"null -> false\", pure = true), so that "
                                + "callers know it",
                        written.formatted("pure = true")
                ),
                marked("MissingContract", "style", """
                        class Use {
                            List<String> l; int n;
                            »public boolean equals(Object o) { return o instanceof Use u && l.equals(u.l); }
                            »public int hashCode() { return l.hashCode(); }
                        }
                        class Impure {
                            int n;
                            »public boolean equals(Object o) { n++; return o == this; }
                            public int hashCode() { return n++; }
                        }
                        class Written {
                            List<String> l;
                            »@Contract("null -> false") public boolean equals(Object o) { return o instanceof Written w && l.equals(w.l); }
                            public int hashCode() { l.forEach(s -> {}); return 1; }
                        }
                        class Kept {
                            @Contract(pure = false) public boolean equals(Object o) { return o == this; }
                            public int hashCode() { throw new IllegalStateException(); }
                        }
                        final class Last {
                            List<String> l;
                            »public int hashCode() { return l.hashCode(); }
                        }""")
        );
    }

    @Test
    void contractsThatAreWrongOrSayTooLittle() throws IOException {
        String body = """
                public final class Use {
                    private int n; private static final List<String> ALL = new ArrayList<>();
                    »@Contract("null -> true; !null -> false") static boolean a(Object o) { return o == null; }
                    »@Contract("null -> true") static boolean b(Object o) { return o != null; }
                    »@Contract(value = "null -> true", pure = true) static boolean c(Object o, int k) { return o == null; }
                    »@Contract("_ -> !null") static Object d(Object o) { return new Object(); }
                    »@Contract(pure = true) int e() { return n++; }
                    »@Contract(value = "-> new", pure = true) static Object f() { System.out.println(); return new Object(); }
                    »@Contract(pure = true) static void g() {}
                    »@Contract("null -> true") private static boolean h(Object o) { return o != null; }
                    @Contract("null -> true") private static boolean i(Object o) { return o == null; }
                    @Contract("null, null -> null; _, _ -> !null") static String j(String s, String t) { ALL.clear(); return s == null && t == null ? null : "a"; }
                    »@Contract("null -> fail") static int k(Object o) { Lib.count++; Lib.take(""); return 1; }
                    @Contract(pure = false) static int l() { return 1; }
                    @Contract(mutates = "this") int m() { return 1; }
                    @Contract("-> new") static Object o() { throw new UnsupportedOperationException(); }
                    static Object p() { throw new UnsupportedOperationException("TODO"); }
                    @Contract(value = "null -> null; _ -> !null", pure = true) static String q(String s) { return s == null ? null : "a"; }
                    @Contract("nil -> true") static boolean r(Object o) { return o == null; }
                }""";
        String completed = "The contract can be completed to @Contract(%s), so that callers know it";
        String wrong = "The contract is wrong; it is @Contract(%s)";
        assertEquals(
                List.of(
                        completed.formatted("value = \"null -> true; !null -> false\", pure = true"),
                        wrong.formatted("value = \"null -> false; !null -> true\", pure = true"),
                        wrong.formatted("value = \"null, _ -> true; !null, _ -> false\", pure = true"),
                        completed.formatted("value = \"_ -> new\", pure = true"),
                        "The contract is wrong, and the method has none",
                        wrong.formatted("\"-> new\""),
                        "The contract is wrong, and the method has none",
                        wrong.formatted("value = \"null -> false; !null -> true\", pure = true"),
                        "The contract is wrong, and the method has none"
                ),
                marked("MissingContract", "style", body)
        );
    }

    @Test
    void aContractIsWrittenBelowOverrideAndDeprecated() throws IOException {
        String source = """
                package q;

                import org.jetbrains.annotations.Contract;

                public final class Use {
                    private int n;

                    @Override
                    @Deprecated
                    public int hashCode() {
                        return n;
                    }

                    @Override public String toString() {
                        return "" + n;
                    }
                }
                """;
        write("q/Use.java", source);
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"style\": {\"MissingContract\": \"warn\"}}}}";
        Config settings = Config.of(dir, Json.object(config, "test"), registry.rules);
        Engine engine = new Engine(project, settings, registry, true, w -> {
        });
        List<Fix.Edit> edits = engine.run("q/Use.java", source, Engine.Mode.CHECK)
                .findings()
                .stream()
                .filter(f -> f.rule().equals("MissingContract"))
                .flatMap(f -> f.fix().edits().stream())
                .toList();
        String fixed = Fix.apply(source, edits);
        assertTrue(fixed.contains("    @Deprecated\n    @Contract(pure = true)\n    public int hashCode"), fixed);
        assertTrue(fixed.contains("    @Override @Contract("), fixed);
    }

    @Test
    void formattingWritesContractsButChangesNone() throws IOException {
        String source = """
                package q;

                import org.jetbrains.annotations.Contract;

                public final class Use {
                    private int n;

                    public static boolean a(Object o) {
                        return o == null;
                    }

                    @Contract("null -> true")
                    public static boolean b(Object o) {
                        return o != null;
                    }

                    @Contract(pure = true)
                    public int c() {
                        return n++;
                    }

                    public int d() {
                        return n;
                    }

                    @Contract("_ -> !null")
                    public static Object e(Object o) {
                        return new Object();
                    }
                }
                """;
        write("q/Use.java", source);
        Project project = new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
        Registry registry = Registry.builtins();
        String config = "{\"linter\": {\"rules\": {\"style\": {\"MissingContract\": \"warn\"}}}}";
        Engine engine = new Engine(
                project,
                Config.of(dir, Json.object(config, "test"), registry.rules),
                registry,
                true,
                w -> {
                }
        );
        String want = source.replace(
                        "    public static boolean a(",
                        "    @Contract(value = \"null -> true; !null -> false\", pure = true)\n    public static "
                                + "boolean a("
                )
                .replace("    public int d", "    @Contract(pure = true)\n    public int d");
        assertEquals(want, engine.run("q/Use.java", source, Engine.Mode.FORMAT).output());
        assertEquals(want, engine.run("q/Use.java", want, Engine.Mode.FORMAT).output());
        assertEquals(
                3,
                engine.run("q/Use.java", want, Engine.Mode.FORMAT)
                        .findings()
                        .stream()
                        .filter(f -> f.rule().equals("MissingContract") && f.fix().onlyIfAsked())
                        .count(),
                "still reported"
        );
        String asked = "{\"linter\": {\"rules\": {\"style\": {\"MissingContract\": \"warn\"}}, "
                + "\"quickFix\": {\"style\": [\"MissingContract\"]}}}";
        Engine fixing = new Engine(
                project,
                Config.of(dir, Json.object(asked, "test"), registry.rules),
                registry,
                true,
                w -> {
                }
        );
        String all = fixing.run("q/Use.java", want, Engine.Mode.FORMAT).output();
        assertEquals(
                want.replace(
                                "@Contract(\"null -> true\")",
                                "@Contract(value = \"null -> false; !null -> true\", pure = true)"
                        )
                        .replace("    @Contract(pure = true)\n    public int c", "    public int c")
                        .replace("@Contract(\"_ -> !null\")", "@Contract(value = \"_ -> new\", pure = true)"),
                all
        );
    }

    @Test
    void methodsThatDoNotFailAsTheirContractSays() throws IOException {
        write("p/Availability.java", """
                package p;
                import org.jspecify.annotations.Nullable;
                public sealed interface Availability<T extends @Nullable Object> {
                    static final class Unknown<T extends @Nullable Object> implements Availability<T> {
                        private final T value; private static int made; public Unknown(T value) { this.value = value; made++; }
                    }
                    final class Checked<T extends @Nullable Object> implements Availability<T> {
                        public Checked(T value) { if (value == null) throw new IllegalArgumentException(); }
                    }
                }""");
        String body = """
                interface Use {
                    record Available<T extends @org.jspecify.annotations.Nullable Object>(T value) {}
                    final class Plain<T> { final T value; Plain(T value) { this.value = value; } }
                    %s@Contract("_ -> fail") static <T extends @org.jspecify.annotations.Nullable Object> Available<T> a(final T value) { return new Available<>(value); }
                    %s@Contract("_ -> fail") static <T> Plain<T> b(final T value) { return new Plain<>(value); }
                    %s@Contract("_ -> fail") static <T> p.Availability<T> c(final T value) { return new p.Availability.Unknown<>(value); }
                    @Contract("_ -> fail") static <T> p.Availability<T> d(final T value) { return new p.Availability.Checked<>(value); }
                    @Contract("_ -> fail") static int e(Runnable r) { r.run(); return 1; }
                    record Compact(Object value) { %sCompact { if (value == null) throw new IllegalArgumentException(); } }
                    @Contract("_ -> fail") static Compact f(Object o) { return new Compact(o); }
                }""";
        marked("Contract", "correctness", body.formatted("", "", "", "")
                .replace("return new Available<>", "return »new Available<>")
                .replace("return new Plain<>", "return »new Plain<>")
                .replace("return new p.Availability.Unknown<>", "return »new p.Availability.Unknown<>"));
        assertEquals(
                List.of(
                        "The contract is wrong; it is @Contract(value = \"_ -> new\", pure = true)",
                        "The contract is wrong; it is @Contract(value = \"_ -> new\", pure = true)",
                        "The contract is wrong; it is @Contract(\"_ -> new\")",
                        "The contract can be written as @Contract(\"null -> fail\"), so that callers know it"
                ),
                marked("MissingContract", "style", body.formatted("»", "»", "»", "»"))
        );
    }

    @Test
    void pureMethodsThatChangeSomethingByACall() throws IOException {
        assertEquals(
                List.of(
                        "The contract says that the method is pure, but it calls 'System.out.println()', which prints",
                        "The contract says that the method is pure, but it calls 'next()', which changes 'n'",
                        "The contract says that the method is pure, but it calls 'twice()', which changes 'n'",
                        "The contract says that the method is pure, but it changes 'all'",
                        "The contract says that the method is pure, but it changes 'l'"
                ),
                marked("Contract", "correctness", """
                        final class Use {
                            int n; final List<String> all = new ArrayList<>(); private final Map<String, String> cache = new HashMap<>();
                            @Contract(pure = true) int a() { »System.out.println(); return 1; }
                            int next() { return n++; } int twice() { next(); return next(); }
                            @Contract(pure = true) int b() { return »next(); }
                            @Contract(pure = true) int c() { return »twice(); }
                            @Contract(pure = true) int d() { »all.add(""); return 1; }
                            @Contract(pure = true) int e(List<String> l) { »l.clear(); return 1; }
                            @Contract(pure = true) int f() { List<String> l = new ArrayList<>(); l.add(""); return l.size(); }
                            @Contract(pure = true) String g(String s) { String v = cache.get(s); if (v == null) cache.put(s, v = ""); return v; }
                            @Contract(pure = true) int h(Use o) { o = new Use(); return o.next(); }
                            @Contract(mutates = "this") int i() { System.out.println(); return next(); }
                            @Contract(pure = true) int j(List<String> l) { l = new ArrayList<>(l); l.add(""); return l.size(); }
                        }""")
        );
    }

    @Test
    void whatNumbersRuleOutIsNotFollowed() throws IOException {
        nullability("""
                class Use {
                    void a(int n) { String s = null; if (n > 5) s = ""; if (n > 7) s.trim(); if (n > 4) »s.trim(); }
                    void b(double d) { String s = null; if (d > 0) s = ""; if (d < 1) »s.trim(); }
                    void c(long n) { String s = n == 0 ? null : ""; if (n >= 1 || n <= -1) s.trim(); if (0 != n) s.trim(); }
                }""");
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
        assertEquals(
                List.of(
                        "Invalid contract: the method has 1 parameter, but the clause 'null, _ -> fail' has 2",
                        "Invalid contract: A constraint is one of null, !null, true, false and _, not 'nil'",
                        "Invalid contract: A contract clause must be in the form 'args -> effect'",
                        "Invalid contract: parameter 'n' is primitive and never null, in the clause 'null -> fail'",
                        "Invalid contract: parameter 's' is not a boolean, in the clause 'true -> fail'",
                        "Invalid contract: 'this' is only for instance methods that return something",
                        "Invalid contract: the method returns nothing, so its clauses can only end in 'fail'",
                        "Invalid contract: there is no parameter 2",
                        "Invalid contract: A pure method must return something"
                ),
                marked("Contract", "correctness", """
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
                        }""")
        );
    }

    @Test
    void contractsTheMethodBreaks() throws IOException {
        assertEquals(
                List.of(
                        "The contract clause '_ -> !null' is violated",
                        "The contract clause 'null -> fail' is violated",
                        "The contract clause 'null -> null' is violated",
                        "The contract clause 'null -> true' is violated",
                        "The contract clause '_, _ -> param1' is violated",
                        "The contract clause '-> this' is violated",
                        "The contract clause '-> new' is violated",
                        "The contract clause 'null -> null' of 'Use.h()' is violated"
                ),
                marked("Contract", "correctness", """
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
                        }""")
        );
    }

    @Test
    void overridingMethodsKeepTheContract() throws IOException {
        assertEquals(
                List.of(
                        "May return null, but overrides 'Parser.parse()', whose contract is '_ -> new'",
                        "The contract clause '_ -> new' of 'Parser.parse()' is violated",
                        "The contract clause '_ -> null' contradicts '_ -> new' of the overridden 'Parser.parse()'",
                        "The contract clause 'null -> !null' contradicts 'null -> null' of the overridden "
                                + "'Parser.maybe()'",
                        "The contract clause '_ -> true' contradicts 'null -> fail' of the overridden 'Parser.valid()'",
                        "The contract clause '_ -> new' of 'Parser.parse()' is violated"
                ),
                marked("Contract", "correctness", """
                        class Use {
                            interface Parser<V> {
                                @Contract(value = "_ -> new", pure = true) V parse(String version);
                                @Contract("null -> null; _ -> !null") V maybe(String version);
                                @Contract("null -> fail") boolean valid(String version);
                            }
                            abstract static class A implements Parser<String> {
                                @Override public @Nullable »String parse(final String version) { return »null; }
                                @Override public @Nullable String maybe(String version) { return version == null ? null : version; }
                            }
                            abstract static class B implements Parser<String> {
                                @Override »@Contract("_ -> null") public abstract String parse(String version);
                                @Override »@Contract("null -> !null") public abstract String maybe(String version);
                                @Override »@Contract("_ -> true") public abstract boolean valid(String version);
                            }
                            abstract static class C implements Parser<String> {
                                @Override @Contract("null -> fail; _ -> !null") public String parse(String version) { Objects.requireNonNull(version); return »version; }
                                @Override @Contract("null -> param1; _ -> new") public abstract String maybe(String version);
                                @Override @Contract("null -> fail; _ -> true") public abstract boolean valid(String version);
                            }
                        }""")
        );
    }

    @Test
    void methodsThatOnlyReadByTheirContract() throws IOException {
        assertEquals(
                List.of(
                        "Result of 'Object.equals()' is ignored",
                        "Result of 'Object.hashCode()' is ignored",
                        "Result of 'Object.toString()' is ignored",
                        "Result of 'Use.equals()' is ignored",
                        "Result of 'List.hashCode()' is ignored",
                        "Result of 'Comparable.compareTo()' is ignored",
                        "Result of 'Use.compareTo()' is ignored"
                ),
                marked("ResultOfMethodCallIgnored", "suspicious", """
                        class Use implements Comparable<Use> {
                            int n;
                            void f(Object o, Use u, List<String> l, Comparable<String> c) {
                                o.»equals(u); o.»hashCode(); o.»toString(); u.»equals(o); l.»hashCode(); c.»compareTo(""); u.»compareTo(u);
                                u.equals(u, 1); u.hashCode(1); boolean b = o.equals(u); Runnable r = () -> o.hashCode();
                            }
                            @Override public boolean equals(Object o) { n++; return o == this; }
                            @Override public int compareTo(Use u) { n++; return 0; }
                            boolean equals(Use u, int k) { return ++n > 0; } int hashCode(int k) { return ++n; }
                        }""")
        );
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
        assertEquals(
                List.of(
                        "A primitive type is never null: @Nullable says nothing",
                        "Both @Nullable and @NotNull",
                        "May return null, but overrides 'I.a()', whose result is annotated as @NotNull",
                        "Parameter 's' is annotated as @NotNull, but in 'I.b()' it is annotated as @Nullable"
                ),
                marked("NullableProblems", "correctness", """
                        class Use {
                            »@Nullable int n;
                            @Nullable »@NotNull String s;
                            @Nullable int[] array;
                            interface I { @NotNull String a(); void b(@Nullable String s); @Nullable String c(); void d(@NotNull String s); }
                            static class C implements I {
                                public @Nullable »String a() { return null; } public void b(»@NotNull String s) {}
                                public @NotNull String c() { return ""; } public void d(@Nullable String s) {}
                            }
                        }""")
        );
    }

    @Test
    void nullableTypeArgumentsWhereNoneMayBeNull() throws IOException {
        assertEquals(
                List.of(
                        "The type argument 'String' of 'a' is @Nullable, but that of parameter 'l' is not @Nullable in "
                                + "@NullMarked code",
                        "The type argument 'String' of 'a' is @Nullable, but that of parameter 'l' is not @Nullable in "
                                + "@NullMarked code",
                        "The type argument 'String' of 'a' is @Nullable, but that of the result of 'give' is not "
                                + "@Nullable in @NullMarked code",
                        "The type argument 'String' of 'maybe()' is @Nullable, but that of 'field' is not @Nullable in "
                                + "@NullMarked code",
                        "The type argument 'Integer' of 'm' is @Nullable, but that of 'x' is not @Nullable in "
                                + "@NullMarked code",
                        "The type argument 'String' of 'a' is @Nullable, but that of parameter 'l' is annotated as "
                                + "@NonNull"
                ),
                marked("NullableProblems", "correctness", """
                        @org.jspecify.annotations.NullMarked
                        class Use<T> {
                            List<String> field = List.of();
                            static class Strings<E> extends ArrayList<E> {}
                            void take(List<String> l) {} void any(List<?> l) {} void also(List<@org.jspecify.annotations.Nullable String> l) {}
                            void upTo(Collection<? extends CharSequence> l) {} void own(List<T> l) {} <E> void each(List<E> l) {} void nothing(List<Void> l) {}
                            List<@org.jspecify.annotations.Nullable String> maybe() { return new ArrayList<>(); }
                            void f(ArrayList<@org.jspecify.annotations.Nullable String> a, List<String> b, List<@org.jspecify.annotations.Nullable Void> n) {
                                take(»a); take(b); any(a); also(a); also(b); upTo(»a); each(a); nothing(n);
                            }
                            List<String> give(List<@org.jspecify.annotations.Nullable String> a) { return »a; }
                            void store() { field = »maybe(); var v = maybe(); List<@org.jspecify.annotations.Nullable String> w = maybe(); }
                            void deep(Map<String, List<@org.jspecify.annotations.Nullable Integer>> m) { Map<String, List<Integer>> x = »m; }
                        }
                        class Unmarked {
                            void take(List<String> l) {} void never(List<@org.jspecify.annotations.NonNull String> l) {}
                            void f(List<@org.jspecify.annotations.Nullable String> a) { take(a); never(»a); }
                        }""")
        );
    }

    @Test
    void rangesAndPatterns() throws IOException {
        assertEquals(
                List.of(
                        "The value 11 is outside the range of parameter 'n', 0 to 10",
                        "The value -1 is outside the range of parameter 'n', 0 to 10",
                        "The value 12 is outside the range of 'field', at least 100",
                        "The value 0 is outside the range of the result of 'g', at least 1"
                ),
                marked("UnsatisfiedRange", "correctness", """
                        class Use {
                            static final int BIG = 10 + 1;
                            @Range(from = 100, to = Long.MAX_VALUE) long field;
                            void f(@Range(from = 0, to = 10) int n) { f(5); f(»BIG); f(n > 1 ? »-1 : 3); f(n + 20); field = »12; field = 100; }
                            @Range(from = 1, to = Long.MAX_VALUE) int g() { Runnable r = () -> { return; }; return »0; }
                        }""")
        );
        assertEquals(
                List.of(
                        "\"A1\" does not match the pattern of parameter 's': [a-z]+",
                        "\"x-\" does not match the pattern of 'field': \\w+",
                        "Not a regular expression, which parameter 'r' has to be"
                ),
                marked("PatternValidation", "correctness", """
                        class Use {
                            @org.intellij.lang.annotations.Pattern("\\\\w+") String field = "ok";
                            void f(@org.intellij.lang.annotations.Identifier String s) { f("abc"); f(»"A1"); f(s + "1"); field = »"x" + "-"; }
                            void g(@org.intellij.lang.annotations.RegExp String r) { g("a+"); g(»"(a"); }
                        }""")
        );
    }
}
