package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GitIgnoreTest {
    @TempDir
    Path repo;

    private void write(String rel, String text) throws IOException {
        Path p = repo.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    @Test
    void patternsAsGitReadsThem() throws IOException {
        Files.createDirectories(repo.resolve(".git/info"));
        write(".gitignore", """
                # build output
                build/
                !**/src/main/**/build/
                *.log
                !keep.log
                /top.txt
                docs/*.html
                **/generated/**
                \\#hash
                trailing.txt  \s
                """);
        write(".git/info/exclude", "local.java\n");
        write("module/.gitignore", "*.tmp\n!important.tmp\n");
        GitIgnore g = new GitIgnore(repo);

        assertTrue(g.ignored("build/A.java"));
        assertTrue(g.ignored("fabric/versions/1.21/build/B.java"));
        assertFalse(g.ignored("core/src/main/java/dev/build/C.java"));
        assertTrue(g.ignored("a.log"));
        assertTrue(g.ignored("deep/b.log"));
        assertFalse(g.ignored("keep.log"));
        assertTrue(g.ignored("top.txt"));
        assertFalse(g.ignored("sub/top.txt"));
        assertTrue(g.ignored("docs/index.html"));
        assertFalse(g.ignored("docs/api/index.html"));
        assertTrue(g.ignored("x/generated/y/Z.java"));
        assertTrue(g.ignored("#hash"));
        assertTrue(g.ignored("trailing.txt"));
        assertTrue(g.ignored("local.java"));
        assertTrue(g.ignored("module/a.tmp"));
        assertFalse(g.ignored("module/important.tmp"));
        assertFalse(g.ignored("other/a.tmp"));
        assertFalse(g.ignored("src/Main.java"));
    }

    @Test
    void aFileInAnIgnoredFolderIsNotIncludedAgain() throws IOException {
        Files.createDirectories(repo.resolve(".git"));
        write(".gitignore", "out/\n!out/Keep.java\n");
        GitIgnore g = new GitIgnore(repo);
        assertTrue(g.ignored("out/Keep.java"));
    }

    @Test
    void aProjectInARepositoryUsesTheGitignoresAboveIt() throws IOException {
        Files.createDirectories(repo.resolve(".git"));
        write(".gitignore", "*.gen.java\nproject/skip/\n");
        write("project/project.jsonc", "{}");
        GitIgnore g = new GitIgnore(repo.resolve("project"));
        assertTrue(g.ignored("A.gen.java"));
        assertTrue(g.ignored("skip/B.java"));
        assertFalse(g.ignored("C.java"));
    }
}
