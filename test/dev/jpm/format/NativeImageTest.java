package dev.jpm.format;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class NativeImageTest {
    @TempDir
    Path dir;

    /**
     * A jpm that logs how it was called and, as jpm-format's JVM build does, writes {@code classpath} to the file
     * in {@code JPM_FORMAT_CLASSPATH_TO}.
     */
    private Path fakeJpm(String classpath) throws IOException {
        assumeFalse(System.getProperty("os.name").toLowerCase().contains("win"), "the fake jpm is a shell script");
        Path jpm = dir.resolve("jpm");
        Files.writeString(jpm, """
                #!/bin/sh
                echo "$* native=$JPM_NATIVE_EXTENSIONS" >> "%s"
                printf '%%s' '%s' > "$JPM_FORMAT_CLASSPATH_TO"
                """.formatted(dir.resolve("calls"), classpath));
        assertTrue(jpm.toFile().setExecutable(true));
        return jpm;
    }

    private List<String> calls() throws IOException {
        Path calls = dir.resolve("calls");
        return Files.exists(calls) ? Files.readAllLines(calls) : List.of();
    }

    @Test
    void asksJpmForTheJvmClasspathOnceAndKeepsIt() throws IOException {
        Path jar = Files.writeString(dir.resolve("jpm-format.jar"), "");
        Path api = Files.writeString(dir.resolve("jpm-api.jar"), "");
        String cp = jar + File.pathSeparator + api;
        Path jpm = fakeJpm(cp);
        Path self = Files.writeString(dir.resolve("dev.jpm.format.Main"), "binary");
        Path cache = dir.resolve("cache");

        assertEquals(cp, NativeImage.fromJpm(jpm.toString(), self, cache, "custom rules"));
        assertEquals(List.of("format --version native=0"), calls());
        assertEquals(cp, NativeImage.fromJpm(jpm.toString(), self, cache, "custom rules"));
        assertEquals(1, calls().size(), "the second call reads the cache");

        Files.setLastModifiedTime(self, FileTime.fromMillis(Files.getLastModifiedTime(self).toMillis() + 60_000));
        assertEquals(cp, NativeImage.fromJpm(jpm.toString(), self, cache, "custom rules"));
        assertEquals(2, calls().size(), "a changed binary asks again");

        Files.delete(api);
        NativeImage.fromJpm(jpm.toString(), self, cache, "custom rules");
        assertEquals(3, calls().size(), "a classpath entry that is gone asks again");
    }

    @Test
    void saysWhatFailedWhenJpmNamesNoClasspath() throws IOException {
        Path jpm = fakeJpm("");
        Path self = Files.writeString(dir.resolve("dev.jpm.format.Main"), "binary");
        FormatException e = assertThrows(FormatException.class,
                () -> NativeImage.fromJpm(jpm.toString(), self, dir.resolve("cache"), "custom rules"));
        assertTrue(e.getMessage().startsWith("custom rules: this runs on a JVM"), e.getMessage());
        assertTrue(e.getMessage().contains("JPM_NATIVE_EXTENSIONS=0"), e.getMessage());
    }
}
