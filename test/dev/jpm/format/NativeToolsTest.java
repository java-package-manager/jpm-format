package dev.jpm.format;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Downloading, checking and caching native tools, against release files the tests make: from a {@code file:} URL
 * and from a local HTTP server, never from the network.
 */
class NativeToolsTest {
    @TempDir
    Path dir;

    private final Path home0 = NativeTools.home;
    private final String platform0 = NativeTools.platform;

    @AfterEach
    void restore() {
        NativeTools.home = home0;
        NativeTools.platform = platform0;
        NativeTools.reset();
    }

    static byte[] tarGz(String name, byte[] content) throws IOException {
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        byte[] header = new byte[512];
        byte[] n = ("./" + name).getBytes(StandardCharsets.UTF_8);
        System.arraycopy(n, 0, header, 0, n.length);
        byte[] mode = "0000755\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(mode, 0, header, 100, mode.length);
        byte[] size = String.format("%011o\0", content.length).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(size, 0, header, 124, size.length);
        header[156] = '0';
        byte[] magic = "ustar\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, header, 257, magic.length);
        byte[] other = new byte[512];
        byte[] o = "README".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(o, 0, other, 0, o.length);
        System.arraycopy("0000000000\0".getBytes(StandardCharsets.US_ASCII), 0, other, 124, 11);
        other[156] = '0';
        tar.write(other);
        tar.write(header);
        tar.write(content);
        tar.write(new byte[(512 - content.length % 512) % 512]);
        tar.write(new byte[1024]);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(gz)) {
            out.write(tar.toByteArray());
        }
        return gz.toByteArray();
    }

    static byte[] zip(String name, byte[] content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private NativeTools.Tool tool(String baseUrl, byte[] tarGz, byte[] zip) {
        return new NativeTools.Tool(
                "fmt",
                "1.2.3",
                baseUrl,
                Map.of(
                        "linux-x64",
                        new NativeTools.Asset("fmt-linux.tar.gz", Hashing.sha256(tarGz), "fmt-linux"),
                        "windows-x64",
                        new NativeTools.Asset("fmt-windows.zip", Hashing.sha256(zip), "fmt-windows.exe")
                )
        );
    }

    @Test
    void platformsAreNamedByOsAndArchitecture() {
        assertEquals("linux-x64", NativeTools.platform("Linux", "amd64"));
        assertEquals("linux-arm64", NativeTools.platform("Linux", "aarch64"));
        assertEquals("macos-arm64", NativeTools.platform("Mac OS X", "aarch64"));
        assertEquals("macos-x64", NativeTools.platform("Mac OS X", "x86_64"));
        assertEquals("windows-x64", NativeTools.platform("Windows 11", "amd64"));
        assertEquals("windows-arm64", NativeTools.platform("Windows 11", "arm64"));
        assertNull(NativeTools.platform("FreeBSD", "amd64"));
        assertNull(NativeTools.platform("Linux", "riscv64"));
    }

    @Test
    void aBinaryIsDownloadedCheckedAndKeptInTheCache() throws IOException {
        byte[] binary = "#!/bin/sh\necho hi\n".getBytes(StandardCharsets.UTF_8);
        byte[] tgz = tarGz("fmt-linux", binary);
        byte[] zip = zip("fmt-windows.exe", "MZ".getBytes(StandardCharsets.UTF_8));
        Path release = Files.createDirectories(dir.resolve("release"));
        Files.write(release.resolve("fmt-linux.tar.gz"), tgz);
        Files.write(release.resolve("fmt-windows.zip"), zip);
        NativeTools.Tool tool = tool(release.toUri().toString(), tgz, zip);
        Path home = dir.resolve("home");

        Path bin = NativeTools.install(tool, home, "linux-x64");
        assertEquals(home.resolve("fmt/1.2.3-linux-x64/fmt"), bin);
        assertEquals("#!/bin/sh\necho hi\n", Files.readString(bin));
        assertTrue(Files.isExecutable(bin));
        try (var files = Files.list(bin.getParent())) {
            assertEquals(1, files.count(), "the download folder is gone");
        }

        Path exe = NativeTools.install(tool, home, "windows-x64");
        assertEquals(home.resolve("fmt/1.2.3-windows-x64/fmt.exe"), exe);
        assertEquals("MZ", Files.readString(exe));

        Files.delete(release.resolve("fmt-linux.tar.gz"));
        assertEquals(bin, NativeTools.install(tool, home, "linux-x64"), "a cached binary needs no download");
    }

    @Test
    void aFileWithAnotherChecksumIsNotUsed() throws IOException {
        byte[] tgz = tarGz("fmt-linux", "real".getBytes(StandardCharsets.UTF_8));
        Path release = Files.createDirectories(dir.resolve("release"));
        Files.write(release.resolve("fmt-linux.tar.gz"), tarGz("fmt-linux", "evil".getBytes(StandardCharsets.UTF_8)));
        NativeTools.Tool tool = tool(release.toUri().toString(), tgz, new byte[0]);
        Path home = dir.resolve("home");
        NativeTools.Unavailable e =
                assertThrows(NativeTools.Unavailable.class, () -> NativeTools.install(tool, home, "linux-x64"));
        assertTrue(
                e.getMessage().contains("not the " + Hashing.sha256(tgz) + " jpm-format pins for fmt 1.2.3"),
                e.getMessage()
        );
        assertFalse(Files.exists(home.resolve("fmt/1.2.3-linux-x64/fmt")));
        try (var files = Files.list(home.resolve("fmt/1.2.3-linux-x64"))) {
            assertEquals(0, files.count(), "nothing of the download is left");
        }
    }

    @Test
    void aPlatformWithoutABinaryAndAMissingFileAreUnavailable() throws IOException {
        NativeTools.Tool tool = tool(dir.resolve("none").toUri().toString(), new byte[0], new byte[0]);
        NativeTools.Unavailable none =
                assertThrows(NativeTools.Unavailable.class, () -> NativeTools.install(tool, dir, null));
        assertTrue(
                none.getMessage().contains("fmt 1.2.3 has no binary for ")
                        && none.getMessage().endsWith("(only for linux-x64, windows-x64)"),
                none.getMessage()
        );
        NativeTools.Unavailable missing =
                assertThrows(NativeTools.Unavailable.class, () -> NativeTools.install(tool, dir, "linux-x64"));
        assertTrue(missing.getMessage().startsWith("could not download fmt 1.2.3 from "), missing.getMessage());
    }

    @Test
    void releaseFilesComeOverHttpAndFailuresAreRemembered() throws IOException {
        byte[] tgz = tarGz("fmt-linux", "bin".getBytes(StandardCharsets.UTF_8));
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        int[] requests = {0};
        server.createContext("/", exchange -> {
            requests[0]++;
            boolean found = exchange.getRequestURI().getPath().equals("/releases/v1.2.3/fmt-linux.tar.gz");
            exchange.sendResponseHeaders(found ? 200 : 404, found ? tgz.length : -1);
            if (found) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(tgz);
                }
            }
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            NativeTools.home = dir.resolve("home");
            NativeTools.platform = "linux-x64";
            NativeTools.Tool tool = tool(base + "/releases/v1.2.3/", tgz, new byte[0]);
            Path bin = NativeTools.binary(tool);
            assertEquals("bin", Files.readString(bin));
            assertSame(bin, NativeTools.binary(tool));
            assertEquals(1, requests[0]);

            NativeTools.Tool gone = new NativeTools.Tool("gone", "1.0.0", base + "/nothing/", tool.assets());
            NativeTools.Unavailable e = assertThrows(NativeTools.Unavailable.class, () -> NativeTools.binary(gone));
            assertTrue(e.getMessage().endsWith("HTTP 404"), e.getMessage());
            assertThrows(NativeTools.Unavailable.class, () -> NativeTools.binary(gone));
            assertEquals(2, requests[0], "a failure is not tried again at once");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void oxfmtPinsABinaryForEveryCommonPlatform() {
        assertEquals(
                Set.of("linux-x64", "linux-arm64", "macos-x64", "macos-arm64", "windows-x64", "windows-arm64"),
                Oxfmt.TOOL.assets().keySet()
        );
        for (NativeTools.Asset a : Oxfmt.TOOL.assets().values()) {
            assertTrue(a.sha256().matches("[0-9a-f]{64}"), a.toString());
            assertTrue(a.archive().startsWith(a.binary().replace(".exe", "")), a.toString());
        }
        assertTrue(Oxfmt.TOOL.baseUrl().endsWith("/oxfmt_v" + Oxfmt.VERSION + "/"));
    }
}
