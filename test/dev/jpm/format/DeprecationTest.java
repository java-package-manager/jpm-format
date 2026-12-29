package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.RuleTester;
import dev.jpm.format.rules.Deprecation;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rule {@code Deprecation}, on a project whose class {@code p.Api} has deprecated members of every kind.
 */
class DeprecationTest {
    @TempDir
    Path dir;

    /**
     * {@code Deprecation}'s findings in {@code q/Use.java}, as {@code line:column message}.
     */
    private List<String> uses(String source) throws IOException {
        return findings("import p.Api;\nimport p.Old;\n" + source, "suspicious/Deprecation ");
    }

    private Project project() throws IOException {
        write("p/Old.java", """
                package p;

                @Deprecated
                public class Old {
                    public static int count;
                }
                """);
        write("p/Api.java", """
                package p;

                public class Api {
                    @Deprecated(since = "2") public int field;
                    @Deprecated public static final int CONSTANT = 1;
                    @Deprecated public Api() {}
                    @Deprecated(forRemoval = true) public Api(int i) {}
                    public Api(String s) {}
                    @Deprecated public void old(String s, int... rest) {}
                    @Deprecated(since = "3", forRemoval = true) public void removed() {}
                    @Deprecated(since = " ") public static void helper() {}
                    /** @deprecated by its Javadoc only */
                    public void documented() {}
                    void same() { old(""); removed(); new Old(); }
                    static class Nested { Api a = new Api(1); }
                    public interface I { @Deprecated void i(); @Deprecated default void d() {} }
                    public interface J extends I {}
                    public abstract static class Abs implements I { public void i() {} @Deprecated public abstract void a(); }
                    public enum E { @Deprecated A, B }
                    @Deprecated public @interface OldAnnotation {}
                    public @interface Ann { @Deprecated int n() default 0; }
                    public record Rec(@Deprecated int c) {}
                    public static class Gen<T> {}
                }
                """);
        return new Project(dir, List.of(new Project.Module(dir, List.of(dir), List.of())), null);
    }

    private List<String> findings(String source, String rule) throws IOException {
        return check(source)
                .stream()
                .filter(f -> f.contains(rule))
                .map(f -> f.replace(rule, ""))
                .toList();
    }

    private List<String> check(String source) throws IOException {
        Project project = project();
        String text = "package q; " + source;
        write("q/Use.java", text);
        Registry registry = Registry.builtins();
        Engine engine =
                new Engine(project, Config.of(dir, Json.object("{}", "test"), registry.rules), registry, true, w -> {
                });
        return engine.run("q/Use.java", text, Engine.Mode.CHECK)
                .findings()
                .stream()
                .map(Finding::brief)
                .toList();
    }

    private void write(String path, String text) throws IOException {
        Path file = dir.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    @Test
    void usesOfEachKindOfElement() throws IOException {
        assertEquals(
                List.of(
                        "4:5 'Old' is deprecated",
                        "5:17 'Old' is deprecated",
                        "7:13 'Api()' is deprecated",
                        "8:13 'Api(int)' is deprecated and marked for removal",
                        "9:11 'field' is deprecated since 2",
                        "9:23 'CONSTANT' is deprecated",
                        "10:11 'old(String, int[])' is deprecated",
                        "11:11 'removed()' is deprecated since 3 and marked for removal",
                        "12:13 'helper()' is deprecated",
                        "13:27 'helper()' is deprecated",
                        "14:51 'Api()' is deprecated",
                        "15:11 'documented()' is deprecated: by its Javadoc only",
                        "17:10 'OldAnnotation' is deprecated"
                ),
                uses("""
                        class Use {
                            Old type;
                            int s = 0 + Old.count;
                            void f(Api a) {
                                new Api();
                                new Api(1);
                                a.field = Api.CONSTANT;
                                a.old("", 1);
                                a.removed();
                                Api.helper();
                                Runnable r = Api::helper;
                                java.util.function.Supplier<Api> c = Api::new;
                                a.documented();
                            }
                            @Api.OldAnnotation int x;
                        }
                        """)
        );
    }

    @Test
    void theReasonComesFromTheSourcesOfALibrary() throws Exception {
        write("build/lib/Lib.java", """
                package lib;

                import java.util.List;
                import java.util.UUID;

                public class Lib<T> {
                    /**
                     * Accounts.
                     *
                     * @param s a name
                     * @deprecated Use {@link #accountsWithMembershipTo(String, UUID)} instead as the string
                     *     return allows <b>ambiguity</b>.
                     * @return names
                     */
                    @Deprecated
                    public List<String> accountsMemberOf(String s, UUID... id) { return null; }
                    /** @deprecated {@code a<b>} &amp; the {@linkplain Lib new one}
                     *
                     *  More. */
                    @Deprecated(since = "2", forRemoval = true) public static class In { }
                    /** @deprecated */ @Deprecated public void none(T t, List<? extends T> l) {}
                    /** @deprecated <p>other <code>x</code><p>second */ @Deprecated public void none(T t, String s) {}
                    @Deprecated public int undocumented;
                }
                """);
        Path classes = Files.createDirectories(dir.resolve("classes")), source = dir.resolve("build/lib/Lib.java");
        assertEquals(
                0,
                ToolProvider.getSystemJavaCompiler()
                        .run(null, null, null, "-nowarn", "-d", classes.toString(), source.toString())
        );
        Path jar = dir.resolve("lib 1.jar"), sources = dir.resolve("lib-sources.jar");
        zip(jar, classes);
        zip(sources, dir.resolve("build"));
        String use = """
                package q;
                class Use {
                    void f(lib.Lib<String> l) {
                        l.accountsMemberOf("", null, null);
                        new lib.Lib.In();
                        l.none("", java.util.List.of());
                        l.none("", "");
                        l.undocumented++;
                    }
                }
                """;
        write("src/q/Use.java", use);
        List<Project.Module> modules = List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of(jar)));
        Project with = new Project(dir, modules, null, Map.of(jar, sources)), without = new Project(dir, modules, null);
        assertEquals(
                List.of(
                        "4:11 'accountsMemberOf(String, UUID[])' is deprecated: Use "
                                + "`#accountsWithMembershipTo(String, UUID)` instead as the string return allows "
                                + "ambiguity.",
                        "5:21 'In' is deprecated since 2 and marked for removal: `a<b>` & the new one",
                        "6:11 'none(Object, List)' is deprecated",
                        "7:11 'none(Object, String)' is deprecated: other `x`",
                        "8:11 'undocumented' is deprecated"
                ),
                deprecated(with, use)
        );
        assertEquals("4:11 'accountsMemberOf(String, UUID[])' is deprecated", deprecated(without, use).getFirst());
        assertNotEquals(without.classpathKey(), with.classpathKey(), "cached results are from other sources");
    }

    @Test
    void theReasonComesFromTheSourcesOfTheJdk() throws IOException {
        Assumptions.assumeTrue(Files.exists(Path.of(System.getProperty("java.home"), "lib", "src.zip")));
        String found = findings("class Use { Object o = new Integer(1); }", "suspicious/Deprecation ").getFirst();
        assertTrue(found.contains("deprecated since 9: It is rarely appropriate to use this constructor."), found);
        assertTrue(found.contains("`#valueOf(int)`"), found);
    }

    private static void zip(Path zip, Path folder) throws IOException {
        try (var out = new ZipOutputStream(Files.newOutputStream(zip)); var walk = Files.walk(folder)) {
            for (Path f : walk.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(folder.relativize(f).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(f));
            }
        }
    }

    private List<String> deprecated(Project project, String text) {
        Registry registry = Registry.builtins();
        Config config = Config.of(dir, Json.object("{}", "test"), registry.rules);
        Engine engine = new Engine(project, config, registry, true, w -> {
        });
        return engine.run("src/q/Use.java", text, Engine.Mode.CHECK)
                .findings()
                .stream()
                .map(Finding::brief)
                .filter(f -> f.contains("suspicious/Deprecation "))
                .map(f -> f.replace("suspicious/Deprecation ", ""))
                .toList();
    }

    @Test
    void notInImportsNorInTheOutermostClassThatDeclaresIt() throws IOException {
        assertEquals(List.of(), findings("""
                import p.Old;
                import static p.Api.CONSTANT;
                import static p.Api.helper;
                class Use {
                    @Deprecated static void old() {}
                    @Deprecated static class OldNested {}
                    void f() { old(); new OldNested(); }
                    static class Nested { void g() { old(); OldNested n = null; } }
                }
                """, "suspicious/Deprecation "));
        assertEquals(List.of("6:21 'old()' is deprecated"), uses("""
                class Use {
                    @Deprecated static void old() {}
                }
                class Other { { Use.old(); } }
                """), "another class of the same file");
    }

    @Test
    void notInDeprecatedCode() throws IOException {
        assertEquals(List.of("8:30 'Old' is deprecated"), uses("""
                @Deprecated class Use extends Old { Old o; void f(Api a) { a.old(""); a.removed(); } class In { Old p; } }
                class B {
                    @Deprecated void f(Old o, Api a) { a.old(""); a.removed(); }
                    @Deprecated Old field = new Old();
                    /** @deprecated by its Javadoc */ void g(Old o) {}
                    void h() { @Deprecated   Old local = null; }
                }
                """), "javac says @Deprecated has no effect on a local variable");
    }

    @Test
    void eachKeySuppressesItsOwnKindOfDeprecation() throws IOException {
        assertEquals(
                List.of(
                        "4:67 'removed()' is deprecated since 3 and marked for removal",
                        "5:52 'old(String, int[])' is deprecated"
                ),
                uses("""
                        class Use {
                            @SuppressWarnings("deprecation") void f(Api a) { a.old(""); a.removed(); }
                            @SuppressWarnings("removal") void g(Api a) { a.old(""); a.removed(); }
                            @SuppressWarnings({"removal", "deprecation"}) void h(Api a) { a.old(""); a.removed(); }
                            @SuppressWarnings("Deprecation") void i(Api a) { a.old(""); a.removed(); }
                            static final String KEY = "deprecation";
                            @SuppressWarnings(KEY) Old o;
                            void j() { @SuppressWarnings("deprecation") Old l = null; }
                            //noinspection Deprecation
                            Old p;
                        }
                        @SuppressWarnings("deprecation") class B extends Old { Old o; }
                        record R(@SuppressWarnings("deprecation") Old o) {}
                        """)
        );
    }

    @Test
    void aSuppressionItNeedsIsNotRedundant() throws IOException {
        List<String> found = findings("""
                import p.*;
                class Use {
                    @SuppressWarnings("deprecation") void f(Api a) { a.old(""); }
                    @SuppressWarnings("removal") void g(Api a) { a.removed(); }
                    @SuppressWarnings("deprecation") void h(Api a) { a.removed(); }
                    @SuppressWarnings("removal") void i(Api a) { a.old(""); }
                }
                @SuppressWarnings("deprecation") class B extends Api {}
                class C extends Api { C() { super(""); } @SuppressWarnings("deprecation") public void old(String s, int... r) {} }
                """, "complexity/RedundantSuppression ");
        assertEquals(
                List.of(
                        "5:23 Redundant suppression: javac reports no deprecation warning here",
                        "6:23 Redundant suppression: javac reports no removal warning here"
                ),
                found
        );
    }

    @Test
    void overridingAndImplicitConstructors() throws IOException {
        assertEquals(
                List.of(
                        "3:7 'Api()' is deprecated",
                        "4:23 'Api()' is deprecated",
                        "5:29 'Api(int)' is deprecated and marked for removal",
                        "7:17 Overrides 'Api.old(String, int[])', which is deprecated",
                        "8:17 Overrides 'Api.removed()', which is deprecated since 3 and marked for removal",
                        "11:49 Overrides 'I.i()', which is deprecated",
                        "11:68 Overrides 'I.d()', which is deprecated",
                        "12:58 Overrides 'Abs.a()', which is deprecated",
                        "13:49 Overrides 'I.i()', which is deprecated",
                        "13:68 Overrides 'I.d()', which is deprecated",
                        "14:26 'Api(int)' is deprecated and marked for removal"
                ),
                uses("""
                        class Use extends Api {}
                        class B extends Api { B(int x) {} }
                        class C extends Api { C() { super(1); } }
                        class D extends Api { D() { super(""); }
                            public void old(String s, int... r) {}
                            public void removed() {}
                        }
                        class E extends D { public void old(String s, int... r) {} public void removed() {} }
                        abstract class F implements Api.I { public void i() {} public void d() {} }
                        class G extends Api.Abs { public void i() {} public void a() {} }
                        abstract class H implements Api.J { public void i() {} public void d() {} }
                        class K { Object o = new Api(1) {}; }
                        class L extends Api { L() { super(""); } @Deprecated public void old(String s, int... r) {} }
                        """)
        );
    }

    @Test
    void silentWithoutTypesAndWhereNamesDoNotResolve() throws IOException {
        assertEquals(
                List.of(),
                RuleTester.of(new Deprecation())
                        .findings("class A { int f() { return new java.util.Date().getYear(); } }"),
                "without types"
        );
        assertEquals(
                List.of("1:49 suspicious/Deprecation 'getYear()' is deprecated"),
                RuleTester.of(new Deprecation())
                        .withTypes()
                        .findings("class A { int f() { return new java.util.Date().getYear(); } }")
                        .stream()
                        .map(f -> f.replaceFirst("deprecated: .*", "deprecated"))
                        .toList(),
                "the reason is there if the JDK has its sources"
        );
        assertEquals(List.of("8:11 'old(String, int[])' is deprecated"), uses("""
                class Use {
                    Missing m;
                    void f(Api a) {
                        m.old("");
                        a.old(1, "wrong");
                        a.old("");
                        missing(a.nothing());
                    }
                }
                """), "what resolves is still certain");
    }

    /**
     * Every finding is on a line where javac warns too, and what javac warns about that has no finding is what the
     * rule leaves out on purpose.
     */
    @Test
    void reportsNothingJavacDoesNotWarnAbout() throws IOException {
        String source = """
                import p.*;
                import static p.Api.helper;
                class Use<T extends Old> implements java.util.function.Supplier<Old> {
                    Api.Gen<? super Old> g; Old[] array = new Old[1];
                    int cases(Api.E e, int i) {
                        switch (e) {
                            case A: return 1;
                            default:
                        }
                        switch (e) {
                            case Api.E.A -> i++;
                            default -> {}
                        }
                        return switch (i) {
                            case Api.CONSTANT -> 2;
                            default -> 3;
                        };
                    }
                    public Old get() { return null; }
                    void f(Object o, Old p) throws Exception {
                        var v = p;
                        java.util.function.Consumer<Old> c = z -> {};
                        boolean b = o instanceof Old;
                        Class<?> k = Old.class;
                        Object e = Api.E.A;
                        int r = new Api.Rec(1).c();
                        if (o instanceof Api.Rec(int n)) r = n;
                        helper();
                    }
                    @Override protected void finalize() {}
                }
                record R(Old o) {}
                record S(Old o) { S { } }
                record T2(int c) { public int c() { return 1; } }
                enum En { X { Old o; }; }
                interface M extends Api.I { void i(); default void d() {} }
                interface N extends Api.J { void i();
                    default void d() {} }
                abstract class P implements Api.J { public void i() {}
                    public void d() {} }
                class Q extends Api.Abs implements Api.I { public void a() {}
                    public void i() {} }
                @Api.Ann(n = 1) class W {}
                @Api.OldAnnotation class Y {}
                @Deprecated class Z { void f(Api a) { a.removed(); } }
                @Api.Ann(n = Api.CONSTANT) class A1 { @Api.Ann(n = Api.CONSTANT) int x;
                    @Api.Ann(n = Api.CONSTANT) void f(@Api.Ann(n = Api.CONSTANT) int p) {}
                    int y = Api.CONSTANT;
                    static final int Z = Api.CONSTANT;
                }
                @SuppressWarnings("" + Api.CONSTANT) class A2 {}
                sealed interface A3 permits A4 {}
                record A4(Old... o) implements A3 {
                    A4 {}
                }
                class A5 extends Api.Gen<Old> { <T extends Old> void g() { this.<Old>g(); new <Old>A5(); } }
                """;
        Set<Integer> found = new TreeSet<>();
        for (String f : findings(source, "suspicious/Deprecation "))
            found.add(Integer.parseInt(f.substring(0, f.indexOf(':'))));
        String text = "package q; " + source;
        Set<Integer> javac = new TreeSet<>();
        for (String key : List.of("deprecation", "removal")) {
            for (long at : project().warnings(dir.resolve("q/Use.java"), text, key)) {
                javac.add((int) text.substring(0, (int) at).lines().count());
            }
        }
        Set<Integer> onlyJavac = new TreeSet<>(javac);
        onlyJavac.removeAll(found);
        assertEquals(Set.of(45), onlyJavac, "a use for removal in deprecated code");
        found.removeAll(javac);
        assertEquals(Set.of(), found);
    }
}
