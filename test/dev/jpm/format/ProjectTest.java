package dev.jpm.format;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.TypeInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.lang.model.element.Element;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectTest {
    @TempDir
    Path dir;

    private Path write(String rel, String text) throws IOException {
        Path p = dir.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
        return p;
    }

    @Test
    void onlyJavacArgsThatChangeWhatResolvesAreUsed() {
        String java = Integer.toString(Runtime.version().feature());
        assertEquals(
                List.of(
                        "--add-exports",
                        "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                        "--add-reads",
                        "a=b",
                        "--add-modules",
                        "ALL-MODULE-PATH",
                        "--enable-preview",
                        "--source",
                        java
                ),
                Project.resolvingArgs(List.of(
                        "-Xlint:all",
                        "-Werror",
                        "--add-exports",
                        "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                        "-parameters",
                        "--add-reads=a=b",
                        "-processor",
                        "x.Y",
                        "--enable-preview",
                        "--add-modules",
                        "ALL-MODULE-PATH",
                        "-d",
                        "out"
                ))
        );
    }

    @Test
    void attributionUsesTheModulesJavacArgs() throws IOException {
        Path file = write("src/a/Trees.java", """
                package a;

                import com.sun.tools.javac.tree.JCTree;

                class Trees {
                    int tag(JCTree t) {
                        return t.getTag().ordinal();
                    }
                }
                """);
        String text = Files.readString(file);
        List<Path> srcs = List.of(dir.resolve("src"));
        Project without = new Project(dir, List.of(new Project.Module(dir, srcs, List.of())), null);
        assertEquals(Map.of(), without.attributeAll(Map.of(file, text), true));
        Project with = new Project(
                dir,
                List.of(new Project.Module(
                        dir,
                        srcs,
                        List.of(),
                        List.of("-Werror", "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED")
                )),
                null
        );
        assertTrue(with.attributeAll(Map.of(file, text), true).containsKey(file.toAbsolutePath().normalize()));
        assertNotEquals(without.batchKey(file), with.batchKey(file));
        assertNotEquals(without.classpathKey(), with.classpathKey());
    }

    /**
     * The file asked for is attributed, not what it uses: an error in the body of a method it calls is not its own, and
     * that body gets its types only when {@link TypeInfo#attributed} is asked for it.
     */
    @Test
    void onlyTheFilesAskedForAreAttributed() throws IOException {
        write("src/a/Far.java", "package a;\n\nclass Far {\n    int n = undefined();\n}\n");
        write("src/a/Used.java", """
                package a;

                class Used extends Base {
                    static String name() {
                        return new Far().toString();
                    }
                }
                """);
        write("src/a/Base.java", "package a;\n\nclass Base {\n    int n = undefined();\n}\n");
        Path file = write("src/a/A.java", """
                package a;

                class A {
                    String f() {
                        return Used.name();
                    }
                }

                class B {
                    int n = new A().f().length();
                }
                """);
        Project p = new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        String text = Files.readString(file);
        assertFalse(p.check(file, text).errors());
        assertTrue(p.check(file, text.replace("Used.name()", "Used.other()")).errors());
        assertEquals(List.of(), p.flowErrors(file, text));
        assertEquals(1, p.flowErrors(file, text.replace("return Used.name();", "")).size());
        assertEquals(List.of(), p.warnings(file, text, "cast"));
        assertEquals(1, p.warnings(file, text.replace("Used.name()", "(String) Used.name()"), "cast").size());

        TypeInfo ti = p.attribute(file, text);
        ClassTree b = (ClassTree) ti.tree().getTypeDecls().getLast();
        assertEquals("int", ti.typeOf(((VariableTree) b.getMembers().getLast()).getInitializer()).toString());
        Element name = ti.elements()
                .getTypeElement("a.Used")
                .getEnclosedElements()
                .stream()
                .filter(e -> e.getSimpleName().contentEquals("name"))
                .findFirst()
                .orElseThrow();
        assertNull(ti.trees().getTypeMirror(returned(ti.trees().getPath(name))));
        assertEquals("java.lang.String", ti.trees().getTypeMirror(returned(ti.attributed(name))).toString());
        assertNull(ti.attributed(ti.elements().getTypeElement("java.lang.String")));
    }

    /**
     * The path of the expression that the method at {@code method} returns first.
     */
    private static TreePath returned(TreePath method) {
        ReturnTree r = (ReturnTree) ((MethodTree) method.getLeaf()).getBody().getStatements().getFirst();
        return new TreePath(new TreePath(method, r), r.getExpression());
    }

    @Test
    void aModularTestFolderKeepsWorkingWithTheModulesAddReads() throws IOException {
        write("src/module-info.java", "module com.acme {\n    exports com.acme;\n}\n");
        write("src/com/acme/Shape.java", "package com.acme;\n\npublic class Shape {\n}\n");
        Path test = write("test/com/acme/test/ShapeTest.java", """
                package com.acme.test;

                import com.acme.Shape;

                class ShapeTest {
                    Shape s = new Shape();
                }
                """);
        Project p = new Project(
                dir,
                List.of(new Project.Module(
                        dir,
                        List.of(dir.resolve("src"), dir.resolve("test")),
                        List.of(),
                        List.of("--add-reads", "com.acme=ALL-UNNAMED", "--add-modules", "jdk.httpserver")
                )),
                null
        );
        assertTrue(p.attributeAll(Map.of(test, Files.readString(test)), true)
                .containsKey(test.toAbsolutePath().normalize()));
    }

    @Test
    void aFileOutsideTheSourceFoldersOfANamedModuleIsAttributed() throws IOException {
        write("src/module-info.java", "module com.acme {\n    exports com.acme;\n}\n");
        write("src/com/acme/Shape.java", "package com.acme;\n\npublic class Shape {\n}\n");
        Path shared = write("versions/1/src/com/acme/v1/Shared.java", """
                package com.acme.v1;

                class Shared {
                    String name = "shared";
                }
                """);
        Project p = new Project(dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null);
        assertTrue(p.attributeAll(Map.of(shared, Files.readString(shared)), true)
                .containsKey(shared.toAbsolutePath().normalize()));
    }

    /**
     * A jar of the classes {@code sources} compile to, by class name, at {@code rel}.
     */
    private Path jar(String rel, Map<String, String> sources) throws IOException {
        Path src = Files.createTempDirectory(dir, "src"), out = Files.createTempDirectory(dir, "out");
        List<String> args = new ArrayList<>(List.of("-d", out.toString()));
        for (Map.Entry<String, String> e : sources.entrySet())
            args.add(
                    write(dir.relativize(src.resolve(e.getKey().replace('.', '/') + ".java")).toString(), e.getValue())
                            .toString()
            );
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        Path jar = dir.resolve(rel);
        try (OutputStream os = Files.newOutputStream(jar);
             JarOutputStream jo = new JarOutputStream(os);
             Stream<Path> files = Files.walk(out)) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                jo.putNextEntry(new JarEntry(out.relativize(f).toString().replace('\\', '/')));
                jo.write(Files.readAllBytes(f));
                jo.closeEntry();
            }
        }
        return jar;
    }

    @Test
    void aNamedModuleIsAttributedWithJpmsSplitOfItsClasspath() throws IOException {
        Path lib = jar("lib.jar", Map.of("lib.Lib", "package lib; public class Lib {}"));
        Path one = jar("one.jar", Map.of("shared.One", "package shared; public class One {}"));
        Path two = jar("two.jar", Map.of("shared.Two", "package shared; public class Two {}"));
        write("src/module-info.java", "module com.acme {\n    requires lib;\n}\n");
        Path file = write("src/com/acme/Shape.java", """
                package com.acme;

                class Shape {
                    lib.Lib lib;
                    shared.One one;
                }
                """);
        Map<Path, String> texts = Map.of(file, Files.readString(file));
        List<Path> srcs = List.of(dir.resolve("src"));
        Project whole = new Project(dir, List.of(new Project.Module(dir, srcs, List.of(lib, one, two))), null);
        assertEquals(Map.of(), whole.attributeAll(texts, true), "every jar on the module path splits package shared");
        Project split = new Project(
                dir,
                List.of(new Project.Module(
                        dir,
                        srcs,
                        List.of(lib, one, two),
                        List.of(),
                        new Project.Split("com.acme", List.of(lib))
                )),
                null
        );
        assertTrue(split.attributeAll(texts, true).containsKey(file.toAbsolutePath().normalize()));
    }

    @Test
    void aChangedJarOrClassFileIsReadAgain() throws IOException {
        Path jar = library("old", 1000), classes = Files.createDirectories(dir.resolve("classes"));
        Path file = write("src/a/A.java", "package a;\n\nclass A {\n    int n = lib.Lib.renamed();\n}\n");
        String text = Files.readString(file);
        Project p = new Project(
                dir,
                List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of(jar, classes))),
                null
        );
        String before = p.classpathKey();
        Project.classpath(before);
        assertTrue(p.check(file, text).errors());
        library("renamed", 5000);
        String after = p.classpathKey();
        assertNotEquals(before, after);
        assertTrue(Project.classpath(after));
        assertFalse(Project.classpath(after));
        assertFalse(p.check(file, text).errors());
        Files.createDirectories(classes.resolve("x"));
        assertEquals(after, p.classpathKey());
        write("classes/x/X.class", "1");
        assertNotEquals(after, p.classpathKey());
    }

    /**
     * {@code lib.jar} anew, with a class {@code lib.Lib} that has a static method {@code name}, changed at {@code time}.
     */
    private Path library(String name, long time) throws IOException {
        Files.deleteIfExists(dir.resolve("lib.jar"));
        Path jar = jar(
                "lib.jar",
                Map.of(
                        "lib.Lib",
                        "package lib;\n\npublic class Lib {\n    public static int " + name
                                + "() {\n        return 1;\n    }\n}\n"
                )
        );
        return Files.setLastModifiedTime(jar, FileTime.fromMillis(time));
    }
}
