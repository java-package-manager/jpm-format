package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeImageTest {
    @TempDir
    Path dir;

    private NativeImage.Jvm jvm(Map<String, String> env) {
        return NativeImage.jvm("custom rules", env::get, dir.resolve("dev.jpm.format.Main"));
    }

    @Test
    void jpmFormatClasspathComesFirst() {
        NativeImage.Jvm j = jvm(Map.of(
                "JPM_FORMAT_CLASSPATH",
                "/dev/format.jar",
                "JPM_EXTENSION_CLASSPATH",
                "/jpm/format.jar",
                "JPM_EXTENSION_JAVA",
                "/jdk/bin/java"
        ));
        assertEquals(new NativeImage.Jvm("/dev/format.jar", null), j);
    }

    @Test
    void theClasspathAndJavaJpmPassesAnExtension() throws IOException {
        Files.writeString(dir.resolve("jpm-format-" + Main.VERSION + "-bundle.jar"), "");
        NativeImage.Jvm j = jvm(
                Map.of("JPM_EXTENSION_CLASSPATH", "/jpm/format.jar:/jpm/api.jar", "JPM_EXTENSION_JAVA", "/jdk/bin/java")
        );
        assertEquals(new NativeImage.Jvm("/jpm/format.jar:/jpm/api.jar", "/jdk/bin/java"), j);
        assertEquals("/jdk/bin/java", j.javaOrJdk());
        assertEquals(
                new NativeImage.Jvm("/jpm/format.jar", null),
                jvm(Map.of("JPM_EXTENSION_CLASSPATH", "/jpm/format.jar"))
        );
    }

    @Test
    void theBundleNextToTheBinary() throws IOException {
        Path bundle = Files.writeString(dir.resolve("jpm-format-" + Main.VERSION + "-bundle.jar"), "");
        assertEquals(new NativeImage.Jvm(bundle.toString(), null), jvm(Map.of("JPM_EXTENSION_CLASSPATH", " ")));
    }

    @Test
    void noneSaysWhereOneComesFrom() {
        FormatException e = assertThrows(FormatException.class, () -> jvm(Map.of()));
        assertTrue(e.getMessage().startsWith("custom rules: this runs on a JVM"), e.getMessage());
        assertTrue(e.getMessage().contains("jpm 0.25.0 or newer passes it in JPM_EXTENSION_CLASSPATH"), e.getMessage());
        assertTrue(e.getMessage().contains("-bundle.jar"), e.getMessage());
    }

    @Test
    void theNewestJavaOfTheProjectAndItsWorkspaceMembers() throws IOException {
        Files.writeString(dir.resolve("project.jsonc"), """
                {
                  "name": "p",
                  "java": 21, // the root's
                  "workspace": ["api", "plugin", "missing"]
                }
                """);
        Files.createDirectories(dir.resolve("api"));
        Files.writeString(dir.resolve("api/project.jsonc"), "{ \"name\": \"api\", \"java\": \"25\" }");
        Files.createDirectories(dir.resolve("plugin"));
        Files.writeString(dir.resolve("plugin/project.jsonc"), "{ \"name\": \"plugin\" }");
        assertEquals(25, NativeImage.projectJava(dir));
    }

    @Test
    void noJavaIsZero() throws IOException {
        assertEquals(0, NativeImage.projectJava(dir));
        Files.writeString(dir.resolve("project.jsonc"), "{ \"name\": \"p\" }");
        assertEquals(0, NativeImage.projectJava(dir));
        Files.writeString(dir.resolve("project.jsonc"), "{ not json");
        assertEquals(0, NativeImage.projectJava(dir));
    }

    @Test
    void javaVersions() {
        assertEquals(25, NativeImage.javaVersion(25L));
        assertEquals(21, NativeImage.javaVersion("21"));
        assertEquals(25, NativeImage.javaVersion("25-graal"));
        assertEquals(0, NativeImage.javaVersion("latest"));
        assertEquals(0, NativeImage.javaVersion(null));
    }

    @Test
    void theHeapStartsWithRoomForWhatTheMachineHas() {
        assertEquals(List.of("-Xmn4096m", "-Xms8192m"), NativeImage.heap(25L << 30, false));
        assertEquals(List.of("-Xmn1024m", "-Xms2048m"), NativeImage.heap(6L << 30, false));
        assertEquals(List.of(), NativeImage.heap(2L << 30, false));
        assertEquals(List.of(), NativeImage.heap(25L << 30, true));
    }
}
