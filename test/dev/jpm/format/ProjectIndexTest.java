package dev.jpm.format;

import dev.jpm.format.api.Finding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the project-wide rules keep between runs: a run with it finds what one without it does, whatever has changed, and
 * attributes no more files than the change reaches.
 */
class ProjectIndexTest {
    private static final String BOTH = "{ \"linter\": { \"rules\": { \"style\": { \"WeakerAccess\": \"warn\" },"
            + " \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }";

    @TempDir
    Path dir;

    private Path lib;
    private final List<String> warnings = new ArrayList<>();

    @BeforeEach
    void project() throws IOException {
        lib = Files.createDirectories(dir.resolve("lib"));
        write("jpm-format.jsonc", BOTH);
        write("src/a/Shape.java", """
                package a;

                public class Shape {
                    public int sides() {
                        return 3;
                    }

                    public Color color() {
                        return new Color();
                    }

                    public void unused() {
                    }
                }
                """);
        write("src/a/Color.java", """
                package a;

                public class Color {
                    public int red(Object o) {
                        return 1;
                    }

                    public int red(String s) {
                        return 2;
                    }
                }
                """);
        write("src/b/User.java", """
                package b;

                class User {
                    int f(a.Shape s) {
                        return s.color().red("");
                    }
                }
                """);
        write("src/b/Alone.java", """
                package b;

                class Alone {
                    int g() {
                        return g();
                    }
                }
                """);
    }

    private void write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    private void replace(String rel, String from, String to) throws IOException {
        String text = Files.readString(dir.resolve(rel));
        assertTrue(text.contains(from), text);
        write(rel, text.replace(from, to));
    }

    private Engine engine() {
        Project p = new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of(lib))), null);
        return Workspace.open(dir, p, false, warnings::add).engine;
    }

    private Map<String, List<String>> found(ProjectIndex index, Map<Path, String> open) throws IOException {
        List<String> all;
        try (var walk = Files.walk(dir.resolve("src"))) {
            all = walk.filter(Files::isRegularFile).map(f -> Config.rel(dir, f)).sorted().toList();
        }
        Map<String, List<String>> out = new HashMap<>();
        engine()
                .projectFindings(all, Engine.Mode.CHECK, index, open)
                .forEach((rel, fs) -> out.put(rel, fs.stream().map(Finding::brief).toList()));
        return out;
    }

    /**
     * The findings with {@code index}, which must be those without one, after which the entries of the files
     * {@code attributed} and no others have been replaced.
     */
    private Map<String, List<String>> check(ProjectIndex index, String... attributed) throws IOException {
        Map<String, String> before = new HashMap<>();
        Map<String, ProjectRules.Facts> facts = new HashMap<>();
        for (String rel : files()) {
            ProjectIndex.Entry e = index.get(rel);
            if (e != null) facts.put(rel, e.facts());
            before.put(rel, e == null ? null : e.key());
        }
        Map<String, List<String>> out = found(index, Map.of());
        assertEquals(found(new ProjectIndex(), Map.of()), out);
        Set<String> replaced = new TreeSet<>();
        for (String rel : files())
            if (before.get(rel) == null || index.get(rel).facts() != facts.get(rel))
                replaced.add(rel.substring(rel.lastIndexOf('/') + 1));
        assertEquals(new TreeSet<>(List.of(attributed)), replaced);
        return out;
    }

    private Set<String> files() throws IOException {
        try (var walk = Files.walk(dir.resolve("src"))) {
            Set<String> out = new HashSet<>();
            walk.filter(Files::isRegularFile).map(f -> Config.rel(dir, f)).forEach(out::add);
            return out;
        }
    }

    @Test
    void aRunAttributesOnlyWhatAChangeReaches() throws IOException {
        ProjectIndex index = new ProjectIndex();
        Map<String, List<String>> first = check(index, "Shape.java", "Color.java", "User.java", "Alone.java");
        assertEquals(
                List.of(
                        "4:16 correctness/UnusedDeclaration Method 'sides()' is never used",
                        "12:17 correctness/UnusedDeclaration Method 'unused()' is never used"
                ),
                first.get("src/a/Shape.java")
        );
        assertEquals(
                List.of("4:16 correctness/UnusedDeclaration Method 'red()' is never used"),
                first.get("src/a/Color.java")
        );
        assertEquals(first, check(index));

        replace("src/a/Shape.java", "return 3;", "return new Color().red(this);");
        assertNull(check(index, "Shape.java")
                .get("src/a/Color.java")
                .stream()
                .filter(f -> f.contains("Unused"))
                .findFirst()
                .orElse(null));
        replace("src/a/Shape.java", "return new Color().red(this);", "return 3;");
        assertEquals(first, check(index, "Shape.java"));

        replace("src/a/Color.java", "red(String s)", "red(StringBuilder s)");
        assertEquals(
                List.of("8:16 correctness/UnusedDeclaration Method 'red()' is never used"),
                check(index, "Shape.java", "Color.java", "User.java").get("src/a/Color.java")
        );
    }

    @Test
    void newMovedAndDeletedFilesCount() throws IOException {
        ProjectIndex index = new ProjectIndex();
        check(index, "Shape.java", "Color.java", "User.java", "Alone.java");
        write("src/a/String.java", "package a;\n\npublic class String {\n}\n");
        assertEquals(
                List.of("8:16 correctness/UnusedDeclaration Method 'red()' is never used"),
                check(index, "Shape.java", "Color.java", "User.java", "String.java").get("src/a/Color.java"),
                "red(String) now takes another type, so red(Object) is called"
        );
        Files.delete(dir.resolve("src/a/String.java"));
        assertEquals(
                List.of("4:16 correctness/UnusedDeclaration Method 'red()' is never used"),
                check(index, "Shape.java", "Color.java", "User.java").get("src/a/Color.java")
        );
        assertNull(index.get("src/a/String.java"));
        Files.delete(dir.resolve("src/b/User.java"));
        assertEquals(
                List.of(
                        "4:16 correctness/UnusedDeclaration Method 'sides()' is never used",
                        "8:18 correctness/UnusedDeclaration Method 'color()' is never used",
                        "12:17 correctness/UnusedDeclaration Method 'unused()' is never used"
                ),
                check(index).get("src/a/Shape.java")
        );
    }

    @Test
    void anErrorTurnsTheRulesOffUntilItIsFixed() throws IOException {
        ProjectIndex index = new ProjectIndex();
        Map<String, List<String>> first = found(index, Map.of());
        replace("src/b/Alone.java", "return g();", "return missing();");
        assertEquals(Map.of(), found(index, Map.of()));
        assertEquals(
                List.of("project-wide rules (WeakerAccess, UnusedDeclaration) skipped: javac reported errors in"
                        + " src/b/Alone.java, or could not read them"),
                warnings
        );
        assertEquals(Map.of(), check(index));
        write("src/b/Broken.java", "package b;\n\nclass Broken {\n");
        assertEquals(Map.of(), found(index, Map.of()));
        Files.delete(dir.resolve("src/b/Broken.java"));
        replace("src/b/Alone.java", "return missing();", "return g();");
        assertEquals(first, check(index, "Alone.java"));
        replace("src/a/Shape.java", "public Color color()", "public Missing color()");
        assertEquals(Map.of(), found(index, Map.of()));
        write("src/a/Missing.java", "package a;\n\npublic class Missing extends Color {\n}\n");
        replace("src/a/Shape.java", "return new Color()", "return new Missing()");
        assertEquals(first.get("src/a/Color.java"), found(index, Map.of()).get("src/a/Color.java"));
    }

    /**
     * {@code Lib} is a class file, so nothing in {@code b.Through} or in the sources it names tells that it uses
     * {@code a.Color}.
     */
    @Test
    void theClasspathCountsAndTypesThatOnlyItNames() throws IOException {
        compile(
                "c/Lib.java",
                "package c;\n\npublic class Lib {\n    public static a.Color color() {\n        return null;\n    "
                        + "}\n}\n"
        );
        write(
                "src/b/Through.java",
                "package b;\n\nclass Through {\n    int h() {\n        return c.Lib.color().red(1);\n    }\n}\n"
        );
        ProjectIndex index = new ProjectIndex();
        assertNull(check(index, "Shape.java", "Color.java", "User.java", "Alone.java", "Through.java")
                .get("src/a/Color.java"));
        replace("src/a/Color.java", "red(String s)", "red(int s)");
        assertNull(check(index, "Shape.java", "Color.java", "User.java", "Through.java").get("src/a/Color.java"));
        compile(
                "c/Lib.java",
                "package c;\n\npublic class Lib {\n    public static Lib color() {\n        return null;\n    }\n\n"
                        + "    public int red(int i) {\n        return i;\n    }\n}\n"
        );
        assertEquals(
                List.of("8:16 correctness/UnusedDeclaration Method 'red()' is never used"),
                check(index, "Shape.java", "Color.java", "User.java", "Alone.java", "Through.java")
                        .get("src/a/Color.java")
        );
    }

    private void compile(String rel, String text) throws IOException {
        write("lib-src/" + rel, text);
        assertEquals(
                0,
                ToolProvider.getSystemJavaCompiler().run(
                        null,
                        null,
                        null,
                        "-implicit:none",
                        "-d",
                        lib.toString(),
                        "-sourcepath",
                        dir.resolve("src").toString(),
                        dir.resolve("lib-src/" + rel).toString()
                )
        );
        Path compiled = lib.resolve(rel.replace(".java", ".class"));
        Files.setLastModifiedTime(
                compiled,
                FileTime.fromMillis(Files.getLastModifiedTime(compiled).toMillis() + text.length())
        );
    }

    @Test
    void openFilesCountAsTheyAreInTheEditor() throws IOException {
        ProjectIndex index = new ProjectIndex();
        Map<String, List<String>> onDisk = found(index, Map.of());
        String open = Files.readString(dir.resolve("src/a/Color.java")).replace("red(String s)", "green(String s)");
        Map<String, List<String>> edited = found(index, Map.of(dir.resolve("src/a/Color.java"), open));
        assertEquals(
                List.of("8:16 correctness/UnusedDeclaration Method 'green()' is never used"),
                edited.get("src/a/Color.java")
        );
        assertEquals(onDisk, found(index, Map.of()));
    }

    @Test
    void theIndexIsKeptOnDiskForTheSameBuild() throws IOException {
        ProjectIndex index = ProjectIndex.open(dir);
        replace("src/a/Shape.java", "return 3;", "return helper();\n    }\n\n    int helper() {\n        return 1;");
        Map<String, List<String>> first = found(index, Map.of());
        assertTrue(
                first.get("src/a/Shape.java").contains("8:9 style/WeakerAccess Method 'helper()' can be private"),
                first.toString()
        );
        index.save();
        ProjectIndex again = ProjectIndex.open(dir);
        for (String rel : files()) assertEquals(index.get(rel), again.get(rel));
        assertEquals(first, check(again));

        write("jpm-format.jsonc", BOTH.replace("\"UnusedDeclaration\": \"warn\"", "\"UnusedDeclaration\": \"off\""));
        assertEquals(
                List.of("8:9 style/WeakerAccess Method 'helper()' can be private"),
                check(again).get("src/a/Shape.java")
        );

        Path file = dir.resolve(".cache/format/project.bin");
        byte[] bytes = Files.readAllBytes(file);
        bytes[3]++;
        Files.write(file, bytes);
        assertNull(ProjectIndex.open(dir).get("src/a/Shape.java"), "another build of jpm-format");
        bytes[3]--;
        Files.write(file, Arrays.copyOf(bytes, bytes.length - 9));
        assertNull(ProjectIndex.open(dir).get("src/a/Shape.java"), "a broken file");
    }

    @Test
    void namesInEscapesAreFound() {
        List<String> names = new ArrayList<>();
        ProjectIndex.names("a.\\u0042c /* d\\x */ \"e-f\"", names::add);
        assertEquals(List.of("a", "Bc", "d", "x", "e", "f"), names);
    }

    @Test
    void resultsDependOnWhatAFileCallsButNotOnOverridableBodies() {
        Map<String, String> before = new HashMap<>(Map.of(
                "A.java",
                "final class A { static String name(boolean b) { return B.name(); } }",
                "B.java",
                "class B { static String name() { return \"x\"; } int size() { return 1; } }",
                "C.java",
                "class C { int f() { return A.name(true).length(); } }",
                "D.java",
                "class D { }"
        ));
        assertEquals(Set.of(), changed(before, "D.java", "class D {  }"));
        assertEquals(Set.of("D.java"), changed(before, "D.java", "class D { int x; }"));
        assertEquals(Set.of(), changed(before, "B.java", before.get("B.java").replace("return 1", "return 2")));
        assertEquals(
                Set.of("A.java", "B.java", "C.java"),
                changed(before, "B.java", before.get("B.java").replace("\"x\"", "null"))
        );
        assertEquals(
                Set.of("B.java", "C.java", "A.java"),
                changed(before, "B.java", before.get("B.java").replace("int size", "long size"))
        );
        assertEquals(
                before.keySet(),
                changed(before, "B.java", "class B { static String name() {"),
                "a file that does not parse may hold anything"
        );
        assertEquals(
                Set.of("A.java", "B.java", "C.java", "D.java"),
                new ProjectIndex()
                        .uses(before, "other")
                        .entrySet()
                        .stream()
                        .filter(e -> !e.getValue().equals(new ProjectIndex().uses(before, "").get(e.getKey())))
                        .map(Map.Entry::getKey)
                        .collect(Collectors.toSet())
        );
    }

    private static Set<String> changed(Map<String, String> before, String file, String text) {
        ProjectIndex index = new ProjectIndex();
        Map<String, String> old = index.uses(before, ""), after = new HashMap<>(before);
        after.put(file, text);
        Set<String> out = new HashSet<>();
        index.uses(after, "").forEach((k, v) -> {
            if (!v.equals(old.get(k))) out.add(k);
        });
        return out;
    }

    @Test
    void aNameMeansOnlyTypesOfPackagesTheFileNames() {
        String user = "package b;\nclass User { Shape s; }\n";
        Map<String, String> texts = new HashMap<>(Map.of(
                "a/Shape.java",
                "package a;\npublic class Shape { Color c; }\n",
                "a/Color.java",
                "package a;\npublic class Color { }\n",
                "b/Shape.java",
                "package b;\nclass Shape { }\n",
                "b/User.java",
                user
        ));
        Map<String, String> changed = new HashMap<>(texts);
        changed.put("a/Color.java", "package a;\npublic class Color { int x; }\n");
        assertTrue(same(texts, changed), "b.Shape is another type");
        for (String now : List.of(
                "import a.*;\n",
                "import a.Shape;\n",
                "import static a.Shape.f;\n",
                "import module m;\n",
                "/** {@link a . Shape} */",
                "/** {@link a./**/Shape} */",
                "import \\u0061.Shape;\n"
        )) {
            for (var t : List.of(texts, changed)) t.put("b/User.java", user.replace("class User", now + "class User"));
            assertTrue(!same(texts, changed), now);
        }
        changed.put("b/User.java", user);
        texts.put("b/User.java", user);
        texts.put("a/Color.java", "class Shape {");
        assertTrue(!same(texts, changed), "a file that does not parse can declare anything");
    }

    private static boolean same(Map<String, String> a, Map<String, String> b) {
        return new ProjectIndex()
                .uses(a, "")
                .get("b/User.java")
                .equals(new ProjectIndex().uses(b, "").get("b/User.java"));
    }
}
