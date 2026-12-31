package dev.jpm.format;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Formatters that are native programs, which jpm-format downloads itself (ADR 0009): a binary per platform from the
 * tool's own release, pinned by version and by the SHA-256 of its archive, checked before anything in it is used,
 * and kept in a cache outside the project ({@link #home}). A tool that cannot be had (no binary for this platform, no
 * network, a checksum that does not match) is {@link Unavailable}; it is tried again after {@link #RETRY_NANOS}.
 */
final class NativeTools {
    /**
     * One platform's release file: its name (after a path, if its folder differs from the others'), the SHA-256 of the file as downloaded, and the binary's path inside it, or
     * the file's own name when the file is the binary.
     */
    record Asset(String archive, String sha256, String binary) {
    }

    /**
     * A tool: its name, the version pinned, the URL its release files are under, and the file of each platform
     * ({@link #platform(String, String)}).
     */
    record Tool(String name, String version, String baseUrl, Map<String, Asset> assets) {
        String key() {
            return name + " " + version;
        }
    }

    /**
     * Why a tool cannot be run; the formatter that needs it leaves the file as it is.
     */
    static final class Unavailable extends RuntimeException {
        Unavailable(String message) {
            super(message);
        }
    }

    /**
     * How long a tool that could not be had is not tried again, so a language server that runs for hours picks it up
     * once the network is back, while one run does not wait for the same failure once per file.
     */
    static final long RETRY_NANOS = Duration.ofMinutes(10).toNanos();

    /**
     * Where binaries are kept: {@code JPM_FORMAT_TOOLS}, else {@code jpm-format/tools} in {@code XDG_CACHE_HOME} or
     * {@code ~/.cache}. Tests replace it.
     */
    static volatile Path home = defaultHome();

    /**
     * This machine's platform, as the assets are keyed, or null if no tool has binaries for it. Tests replace it.
     */
    static volatile String platform = platform(System.getProperty("os.name"), System.getProperty("os.arch"));

    private record Failure(String message, long at) {
    }

    private static final Map<String, Path> FOUND = new ConcurrentHashMap<>();
    private static final Map<String, Failure> FAILED = new ConcurrentHashMap<>();

    private NativeTools() {
    }

    static Path defaultHome() {
        String own = System.getenv("JPM_FORMAT_TOOLS");
        if (own != null && !own.isBlank()) return Path.of(own);
        String xdg = System.getenv("XDG_CACHE_HOME");
        Path cache = xdg != null && !xdg.isBlank() ? Path.of(xdg) : Path.of(System.getProperty("user.home"), ".cache");
        return cache.resolve("jpm-format").resolve("tools");
    }

    /**
     * {@code linux-x64}, {@code linux-arm64}, {@code macos-x64}, {@code macos-arm64}, {@code windows-x64} or
     * {@code windows-arm64}; null for any other system.
     */
    static String platform(String osName, String osArch) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        String o = os.startsWith("linux")
                ? "linux"
                : os.startsWith("mac") || os.startsWith("darwin")
                        ? "macos"
                        : os.startsWith("windows") ? "windows" : null;
        String a = switch (arch) {
            case "amd64", "x86_64", "x64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> null;
        };
        return o == null || a == null ? null : o + "-" + a;
    }

    /**
     * Forgets what was found and what failed, for tests.
     */
    static void reset() {
        FOUND.clear();
        FAILED.clear();
    }

    /**
     * The tool's binary for this platform, downloaded and checked first if it is not in the cache yet.
     *
     * @throws Unavailable if it cannot be had
     */
    static Path binary(Tool tool) {
        Path found = FOUND.get(tool.key());
        if (found != null) return found;
        synchronized (NativeTools.class) {
            found = FOUND.get(tool.key());
            if (found != null) return found;
            Failure failed = FAILED.get(tool.key());
            if (failed != null && System.nanoTime() - failed.at() < RETRY_NANOS)
                throw new Unavailable(failed.message());
            try {
                Path p = install(tool, home, platform);
                FOUND.put(tool.key(), p);
                FAILED.remove(tool.key());
                return p;
            } catch (Unavailable e) {
                FAILED.put(tool.key(), new Failure(e.getMessage(), System.nanoTime()));
                throw e;
            }
        }
    }

    /**
     * The binary in {@code home}, installed there from the tool's release file for {@code platform} if it is not
     * there yet: the file is downloaded into a folder of its own, its SHA-256 checked against the pinned one, and
     * the binary moved into place only after that, so a binary in the cache is always one that came from a checked
     * file.
     */
    static Path install(Tool tool, Path home, String platform) {
        Asset asset = platform == null ? null : tool.assets().get(platform);
        if (asset == null) {
            throw new Unavailable(tool.key() + " has no binary for " + System.getProperty("os.name")
                    + " on " + System.getProperty("os.arch")
                    + " (only for " + String.join(", ", new TreeSet<>(tool.assets().keySet())) + ")");
        }
        Path dir = home.resolve(tool.name()).resolve(tool.version() + "-" + platform);
        Path bin = dir.resolve(platform.startsWith("windows") ? tool.name() + ".exe" : tool.name());
        if (Files.isRegularFile(bin)) return bin;
        String url = tool.baseUrl() + asset.archive();
        Path tmp = null;
        try {
            Files.createDirectories(dir);
            tmp = Files.createTempDirectory(dir, ".download-");
            Path archive = tmp.resolve(asset.archive().substring(asset.archive().lastIndexOf('/') + 1));
            fetch(url, archive);
            String actual = Hashing.sha256(Files.readAllBytes(archive));
            if (!actual.equalsIgnoreCase(asset.sha256())) {
                throw new Unavailable(url + " has SHA-256 " + actual + ", not the " + asset.sha256()
                        + " jpm-format pins for " + tool.key() + ", so it was not used");
            }
            Path extracted = tmp.resolve(bin.getFileName());
            extract(archive, asset.binary(), extracted);
            if (!extracted.toFile().setExecutable(true)) throw new AccessDeniedException(extracted.toString());
            try {
                Files.move(extracted, bin, StandardCopyOption.ATOMIC_MOVE);
            } catch (FileAlreadyExistsException e) {
                return bin;
            }
            return bin;
        } catch (IOException | IllegalArgumentException e) {
            throw new Unavailable("could not download " + tool.key() + " from " + url + ": " + describe(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("interrupted while downloading " + tool.key());
        } finally {
            if (tmp != null) delete(tmp);
        }
    }

    private static final Pattern POSITION = Pattern.compile(":(\\d+):(\\d+): ?(.+)");

    /**
     * What {@code tool} prints for the file {@code name}, started by {@code p}. When it fails, the first position it
     * names ({@code file:line:column: message}) is a syntax error there.
     */
    static String output(String tool, ProcessBuilder p, String name) throws IOException, InterruptedException {
        Process process = p.redirectErrorStream(true).start();
        process.getOutputStream().close();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() == 0) return out;
        Matcher m = POSITION.matcher(out);
        if (m.find()) {
            throw new SpotlessSteps.SyntaxError(
                    m.group(3).strip(),
                    Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2))
            );
        }
        throw new FormatException(tool + " failed on " + name + ": " + (out.isBlank() ? "no output" : out.strip()));
    }

    /**
     * What a tool that formats its standard input prints for {@code text}. It runs in an empty temporary folder, so it
     * finds no config of the project by itself. When it fails, the first match of {@code error} in what it printed as
     * errors ({@code line}, {@code message} and, if it has one, {@code column}) is a syntax error there. A program the
     * system cannot start, such as one built for another libc, is {@link Unavailable}.
     */
    static String filter(String tool, Path binary, List<String> args, String text, String name, Pattern error)
            throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("jpm-format-" + tool + "-");
        try {
            Path in = Files.writeString(dir.resolve("in"), text, StandardCharsets.UTF_8);
            Path err = dir.resolve("err");
            List<String> command = new ArrayList<>(List.of(binary.toString()));
            command.addAll(args);
            Process process;
            try {
                process = new ProcessBuilder(command)
                        .directory(Files.createDirectory(dir.resolve("work")).toFile())
                        .redirectInput(in.toFile())
                        .redirectError(err.toFile())
                        .start();
            } catch (IOException e) {
                throw new Unavailable("cannot run " + binary + ": " + describe(e));
            }
            String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() == 0) return out;
            @SuppressWarnings("ReadWriteStringCanBeUsed")
            String errors = new String(Files.readAllBytes(err), StandardCharsets.UTF_8);
            Matcher m = error.matcher(errors);
            if (m.find()) {
                String column = m.namedGroups().containsKey("column") ? m.group("column") : "1";
                throw new SpotlessSteps.SyntaxError(
                        m.group("message").strip(),
                        Integer.parseInt(m.group("line")),
                        Integer.parseInt(column)
                );
            }
            throw new FormatException(
                    tool + " failed on " + name + ": " + (errors.isBlank() ? "no output" : errors.strip())
            );
        } finally {
            delete(dir);
        }
    }

    /**
     * {@code file:line:column: message}, as most tools report an error.
     */
    static final Pattern AT_FILE = Pattern.compile(":(?<line>\\d+):(?<column>\\d+): ?(?<message>.+)");

    private static String describe(Exception e) {
        if (e instanceof FileSystemException f)
            return "cannot write " + f.getFile() + (f.getReason() == null ? "" : " (" + f.getReason() + ")");
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static void fetch(String url, Path to) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        if ("file".equals(uri.getScheme())) {
            Files.copy(Path.of(uri), to, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        HttpClient http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<Path> r = http.send(
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofMinutes(2))
                        .header("User-Agent", "jpm-format/" + Main.VERSION)
                        .build(),
                HttpResponse.BodyHandlers.ofFile(to)
        );
        if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode());
    }

    /**
     * Copies the entry {@code name} of a {@code .zip}, {@code .whl} (a Python wheel) or {@code .tar.gz} file, or the file itself if that is its name,
     * to {@code to}.
     */
    static void extract(Path archive, String name, Path to) throws IOException {
        String file = archive.getFileName().toString();
        if (file.equals(name)) {
            Files.copy(archive, to, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        try (InputStream in = Files.newInputStream(archive)) {
            if (file.endsWith(".zip") || file.endsWith(".whl")) {
                try (ZipInputStream zip = new ZipInputStream(in)) {
                    for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                        if (!e.isDirectory() && strip(e.getName()).equals(name)) {
                            Files.copy(zip, to, StandardCopyOption.REPLACE_EXISTING);
                            return;
                        }
                    }
                }
            } else if (file.endsWith(".tar.gz") || file.endsWith(".tgz")) {
                if (untar(new GZIPInputStream(in), name, to)) return;
            } else {
                throw new IOException(file + " is neither a .zip nor a .tar.gz file");
            }
        }
        throw new IOException(file + " has no " + name);
    }

    private static boolean untar(InputStream in, String name, Path to) throws IOException {
        byte[] header = new byte[512];
        while (in.readNBytes(header, 0, 512) == 512) {
            if (header[0] == 0) return false;
            String entry = text(header, 0, 100);
            String prefix = "ustar".equals(text(header, 257, 5)) ? text(header, 345, 155) : "";
            if (!prefix.isEmpty()) entry = prefix + "/" + entry;
            String octal = text(header, 124, 12).trim();
            long size = octal.isEmpty() ? 0 : Long.parseLong(octal, 8);
            char type = (char) header[156];
            if ((type == '0' || type == 0) && strip(entry).equals(name)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                long left = size;
                byte[] buf = new byte[8192];
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new IOException("the tar file ends inside " + entry);
                    out.write(buf, 0, n);
                    left -= n;
                }
                Files.write(to, out.toByteArray());
                return true;
            }
            in.skipNBytes((size + 511) / 512 * 512);
        }
        return false;
    }

    private static String text(byte[] b, int from, int length) {
        int end = from;
        while (end < from + length && b[end] != 0) end++;
        return new String(b, from, end - from, StandardCharsets.UTF_8);
    }

    private static String strip(String entry) {
        return entry.startsWith("./") ? entry.substring(2) : entry;
    }

    private static void delete(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (IOException ignored) {
        }
    }
}
