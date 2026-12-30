package dev.jpm.format;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Formatters built from a branch, from Git repositories in a folder whose build tool wrappers are fakes.
 */
class GitBuildTest {
    private static final String FORMATTER = "src/main/java/com/google/googlejavaformat/java/Formatter.java";

    @TempDir
    Path dir;

    private final Path home0 = GitBuild.home;
    private final Supplier<String> java0 = GitBuild.java;
    private Path repo;

    @BeforeEach
    void repository() throws IOException, InterruptedException {
        GitBuild.home = dir.resolve("formatters");
        GitBuild.java = () -> System.getProperty("java.home");
        repo = Files.createDirectory(dir.resolve("repo"));
        git("init", "-q", "-b", "main");
        git("config", "uploadpack.allowAnySHA1InWant", "true");
    }

    @AfterEach
    void restore() {
        GitBuild.home = home0;
        GitBuild.java = java0;
    }

    @Test
    void theCommitIsThatOfTheBranchOrWhatATagNames() {
        String a = "a".repeat(40), b = "b".repeat(40), c = "c".repeat(40);
        String listed = a + "\trefs/tags/v1\n" + b + "\trefs/tags/v1^{}\n" + c + "\trefs/heads/v2\n" + a
                + "\trefs/tags/v2\n" + a + "\trefs/heads/x/v3\n";
        assertEquals(b, GitBuild.pick(listed, "v1"));
        assertEquals(c, GitBuild.pick(listed, "v2"));
        assertNull(GitBuild.pick(listed, "v3"), "x/v3 is another branch");
    }

    @Test
    void urlsLeaveOutTheFolderInTheRepository() {
        assertEquals("https://github.com/me/repo.git", GitBuild.url("github:me/repo/fmt"));
        assertEquals("https://codeberg.org/me/repo.git", GitBuild.url("codeberg:me/repo"));
        assertEquals("https://gitlab.com/group/sub/repo.git", GitBuild.url("gitlab:group/sub/repo"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void gradleBuildsTheModuleWithTheFormatterOncePerCommit() throws IOException, InterruptedException {
        write("settings.gradle", "");
        write("other/src/main/java/a/B.java", "");
        write("fmt/" + FORMATTER, "");
        write("gradlew", """
                echo built >> "%s"
                for a in "$@"; do
                  case "$a" in
                    -Djpm.format.out=*) out="${a#*=}" ;;
                    -Djpm.format.module=*) module="${a#*=}" ;;
                  esac
                done
                touch "$out/$(basename "$module").jar" "$out/guava.jar"
                """.formatted(dir.resolve("log")));
        commit();
        for (int i = 0; i < 2; i++) assertEquals(List.of("fmt.jar", "guava.jar"), names(jars("main")));
        assertEquals("built\n", Files.readString(dir.resolve("log")));
        String before = GitBuild.commit(uri(), "main");
        write("README.md", "new");
        commit();
        assertEquals(before, GitBuild.commit(uri(), "main"), "a branch is looked up once a day");
        age();
        assertNotEquals(before, GitBuild.commit(uri(), "main"));
        jars("main");
        assertEquals("built\nbuilt\n", Files.readString(dir.resolve("log")));
        assertEquals(List.of("fmt.jar", "guava.jar"), names(GitBuild.jars(uri(), before)), "a commit by its SHA-1");
        try (Stream<Path> left = Files.walk(GitBuild.home, 2)) {
            assertEquals(0, left.filter(p -> p.getFileName().toString().startsWith("build-")).count());
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void mavensJarIsTheModulesOwnAndItsDependencies() throws IOException, InterruptedException {
        write("pom.xml", "<project/>");
        write("core/pom.xml", "<project/>");
        write("core/" + FORMATTER, "");
        write("mvnw", """
                echo "$@" > "%s"
                for a in "$@"; do
                  case "$a" in -DoutputDirectory=*) touch "${a#*=}/guava.jar" ;; esac
                done
                mkdir core/target
                touch core/target/fmt-1.jar core/target/fmt-1-sources.jar core/target/original-f.jar
                """.formatted(dir.resolve("log")));
        commit();
        assertEquals(List.of("0-fmt-1.jar", "guava.jar"), names(jars("main")));
        assertTrue(Files.readString(dir.resolve("log")).contains("-pl core -am"));
    }

    @Test
    void whatCannotBeBuiltSaysWhy() throws IOException, InterruptedException {
        write("README.md", "");
        commit();
        assertTrue(message("nope").contains("has no branch or tag nope"));
        assertTrue(message("main").contains("has no source of"), message("main"));
        write(FORMATTER, "");
        commit();
        age();
        assertTrue(assertThrows(FormatException.class, () -> GitBuild.jars(uri() + "/", "main")).getMessage()
                .contains("builds with neither jpm, Gradle nor Maven"));
    }

    @Test
    void jpmBuildsItsOwnProjects() throws IOException, InterruptedException {
        write("project.jsonc", "{}");
        write("build.gradle", "");
        commit();
        assertNull(jars("main"));
        assertNull(jars("main"), "and from the cache");
    }

    @Test
    void cachedResultsBelongToTheCommit() {
        assertEquals("", ExternalFormatter.commits(Map.of("java", Map.of("style", "jpm"))));
        String sha = "d".repeat(40);
        assertEquals(
                sha + "\n",
                ExternalFormatter.commits(
                        Map.of("overrides", List.of(Map.of("java", Map.of("style", "github:a/b#" + sha))))
                )
        );
    }

    private String message(String ref) {
        return assertThrows(FormatException.class, () -> jars(ref)).getMessage();
    }

    private String uri() {
        return repo.toUri().toString().replaceAll("/$", "");
    }

    private List<Path> jars(String ref) {
        return GitBuild.jars(uri(), ref);
    }

    private static List<String> names(List<Path> jars) {
        return jars.stream().map(p -> p.getFileName().toString()).toList();
    }

    private void age() throws IOException {
        FileTime old = FileTime.from(Instant.now().minus(GitBuild.FRESH).minusSeconds(60));
        try (Stream<Path> files = Files.walk(GitBuild.home)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".commit")).toList())
                Files.setLastModifiedTime(p, old);
        }
    }

    private void write(String file, String text) throws IOException {
        Path at = repo.resolve(file);
        Files.createDirectories(at.getParent());
        Files.writeString(at, text);
    }

    private void commit() throws IOException, InterruptedException {
        git("add", "-A");
        git("-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false", "commit", "-qm", "c");
    }

    private void git(String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Process p = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
    }
}
