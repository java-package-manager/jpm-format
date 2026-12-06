package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
                "JPM_FORMAT_CLASSPATH", "/dev/format.jar",
                "JPM_EXTENSION_CLASSPATH", "/jpm/format.jar",
                "JPM_EXTENSION_JAVA", "/jdk/bin/java"));
        assertEquals(new NativeImage.Jvm("/dev/format.jar", null), j);
    }

    @Test
    void theClasspathAndJavaJpmPassesAnExtension() throws IOException {
        Files.writeString(dir.resolve("jpm-format-" + Main.VERSION + "-bundle.jar"), "");
        NativeImage.Jvm j = jvm(Map.of(
                "JPM_EXTENSION_CLASSPATH", "/jpm/format.jar:/jpm/api.jar",
                "JPM_EXTENSION_JAVA", "/jdk/bin/java"));
        assertEquals(new NativeImage.Jvm("/jpm/format.jar:/jpm/api.jar", "/jdk/bin/java"), j);
        assertEquals("/jdk/bin/java", j.javaOrJdk());
        assertEquals(new NativeImage.Jvm("/jpm/format.jar", null), jvm(Map.of("JPM_EXTENSION_CLASSPATH", "/jpm/format.jar")));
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
}
