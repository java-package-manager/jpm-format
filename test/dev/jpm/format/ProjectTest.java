package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
        assertEquals(List.of(
                        "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                        "--add-reads", "a=b",
                        "--add-modules", "ALL-MODULE-PATH",
                        "--enable-preview", "--source", java),
                Project.resolvingArgs(List.of(
                        "-Xlint:all", "-Werror", "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED",
                        "-parameters", "--add-reads=a=b", "-processor", "x.Y", "--enable-preview",
                        "--add-modules", "ALL-MODULE-PATH", "-d", "out")));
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
        Project with = new Project(dir, List.of(new Project.Module(dir, srcs, List.of(),
                List.of("-Werror", "--add-exports", "jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED"))), null);
        assertTrue(with.attributeAll(Map.of(file, text), true).containsKey(file.toAbsolutePath().normalize()));
        assertNotEquals(without.batchKey(file), with.batchKey(file));
        assertNotEquals(without.classpathKey(), with.classpathKey());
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
        Project p = new Project(dir, List.of(new Project.Module(
                dir, List.of(dir.resolve("src"), dir.resolve("test")), List.of(),
                List.of("--add-reads", "com.acme=ALL-UNNAMED", "--add-modules", "jdk.httpserver"))), null);
        assertTrue(p.attributeAll(Map.of(test, Files.readString(test)), true)
                .containsKey(test.toAbsolutePath().normalize()));
    }

    /**
     * A jar of the classes {@code sources} compile to, by class name, at {@code rel}.
     */
    private Path jar(String rel, Map<String, String> sources) throws IOException {
        Path src = Files.createTempDirectory(dir, "src"), out = Files.createTempDirectory(dir, "out");
        List<String> args = new ArrayList<>(List.of("-d", out.toString()));
        for (Map.Entry<String, String> e : sources.entrySet())
            args.add(write(dir.relativize(src.resolve(e.getKey().replace('.', '/') + ".java")).toString(), e.getValue())
                    .toString());
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));
        Path jar = dir.resolve(rel);
        try (OutputStream os = Files.newOutputStream(jar); JarOutputStream jo = new JarOutputStream(os);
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
        Project split = new Project(dir, List.of(new Project.Module(dir, srcs, List.of(lib, one, two), List.of(),
                new Project.Split("com.acme", List.of(lib)))), null);
        assertTrue(split.attributeAll(texts, true).containsKey(file.toAbsolutePath().normalize()));
    }
}
