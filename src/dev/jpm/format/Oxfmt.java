package dev.jpm.format;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The {@code oxfmt} step: <a href="https://oxc.rs/docs/guide/usage/formatter/">oxfmt</a>'s standalone binary, which
 * formats Markdown, JavaScript, TypeScript, CSS, HTML, GraphQL and more without Node (ADR 0009). The binary has no
 * standard input mode, so files are written to a temporary folder, formatted there in place with a config
 * jpm-format writes, and read back: many in one run ({@link #prepare}), or one alone.
 *
 * <p>jpm-format's defaults ({@link #DEFAULTS}) under the step's {@code "options"}: {@code embeddedLanguageFormatting}
 * is {@code "off"}, so code blocks and YAML front matter in Markdown stay as written. {@code "config"} names an oxfmt
 * config file in the project to use instead.
 */
final class Oxfmt implements SpotlessSteps.Batch {
    static final String VERSION = "0.82.0";

    /**
     * oxfmt's release files, from {@code https://github.com/oxc-project/oxc/releases/tag/oxfmt_v0.82.0}, with the
     * SHA-256 GitHub lists for each. Linux takes the static musl builds, which run on any libc.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "oxfmt",
            VERSION,
            "https://github.com/oxc-project/oxc/releases/download/oxfmt_v" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "oxfmt-x86_64-unknown-linux-musl.tar.gz",
                            "78f20c52eb6ba580fe856c7aef8a8f4778971137a315c6338e9b271e437d9579",
                            "oxfmt-x86_64-unknown-linux-musl"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "oxfmt-aarch64-unknown-linux-musl.tar.gz",
                            "f0f95c0c93e498eda6455ac73a96266b6db5d54d05f2e1e4010736f8b7537b24",
                            "oxfmt-aarch64-unknown-linux-musl"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "oxfmt-x86_64-apple-darwin.tar.gz",
                            "f024ea7e6137012938af8253cca16e0ae6bc7cac710c018d6b48c67f263881cb",
                            "oxfmt-x86_64-apple-darwin"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "oxfmt-aarch64-apple-darwin.tar.gz",
                            "cf2e332a6b53b981ca48e568c9f3891dc607d6dec1e60cb1b7a5404f68b89866",
                            "oxfmt-aarch64-apple-darwin"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "oxfmt-x86_64-pc-windows-msvc.zip",
                            "526ed71867d29e5cc6548872a19576fa7d37b65e2c181628a923ad36d75a4b62",
                            "oxfmt-x86_64-pc-windows-msvc.exe"
                    ),
                    "windows-arm64",
                    new NativeTools.Asset(
                            "oxfmt-aarch64-pc-windows-msvc.zip",
                            "42ab816284cd3a748c96eb11d2d786f64dd6ee2ebcf4a598e165a84d78f50870",
                            "oxfmt-aarch64-pc-windows-msvc.exe"
                    )
            )
    );

    /**
     * The oxfmt options jpm-format sets, under the step's own.
     */
    static final Map<String, Object> DEFAULTS = Map.of("embeddedLanguageFormatting", "off");

    private static final Pattern POSITION = Pattern.compile("\\[[^\\]\\n]*:(\\d+):(\\d+)]");

    private final Supplier<Path> binary;
    private final Path configFile;
    private final String json;
    private final Map<File, Formatted> formatted = new ConcurrentHashMap<>();

    /**
     * What {@link #prepare} made of a file's text.
     */
    private record Formatted(String text, String output) {
    }

    private Oxfmt(Supplier<Path> binary, Path configFile, String json) {
        this.binary = binary;
        this.configFile = configFile;
        this.json = json;
    }

    /**
     * The step, running the binary {@code binary} supplies; it is asked for on the first file, so a run that formats
     * no such file downloads nothing.
     */
    static SpotlessSteps.Fn fn(Path root, SpotlessSteps.Step s, Supplier<Path> binary) {
        Object config = s.options().get("config");
        Object options = s.options().get("options");
        if (config != null && options != null)
            throw new FormatException("files.steps: oxfmt takes \"config\" or \"options\", not both");
        Path configFile = null;
        String json;
        if (config != null) {
            if (!(config instanceof String path))
                throw new FormatException("files.steps: \"config\" of oxfmt must be a path");
            configFile = root.resolve(path).toAbsolutePath();
            json = null;
        } else {
            if (options != null && !(options instanceof Map<?, ?>))
                throw new FormatException("files.steps: \"options\" of oxfmt must be an object of oxfmt options");
            Map<String, Object> merged = new LinkedHashMap<>(DEFAULTS);
            if (options instanceof Map<?, ?> m) m.forEach((k, v) -> merged.put(String.valueOf(k), v));
            json = Json.write(merged);
        }
        return new Oxfmt(binary, configFile, json);
    }

    @Override
    public String format(String text, File file) throws IOException, InterruptedException {
        Formatted f = formatted.remove(file);
        if (f != null && f.text().equals(text)) return f.output();
        Path at = Path.of("file", file.getName());
        return run(Map.of(at, text), file.getName()).get(at);
    }

    /**
     * Formats several files in one run of oxfmt, for {@link #format} to take. When the run fails, as for a file oxfmt
     * cannot parse, or oxfmt cannot be had, nothing is kept, and each file gets a run and an error of its own.
     */
    @Override
    public void prepare(Map<File, String> files) {
        Map<File, Path> at = new LinkedHashMap<>();
        Map<Path, String> texts = new LinkedHashMap<>();
        files.forEach((file, text) -> {
            Path p = Path.of(String.valueOf(at.size()), file.getName());
            at.put(file, p);
            texts.put(p, text);
        });
        try {
            Map<Path, String> out = run(texts, "several files");
            at.forEach((file, p) -> formatted.put(file, new Formatted(files.get(file), out.get(p))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ignored) {
        }
    }

    /**
     * Formats {@code texts}, each written to its path in a temporary folder, and gives what oxfmt made of them.
     * {@code name} is what an error calls them.
     */
    private Map<Path, String> run(Map<Path, String> texts, String name) throws IOException, InterruptedException {
        Path program = binary.get();
        Path dir = Files.createTempDirectory("jpm-format-oxfmt-");
        try {
            Path work = Files.createDirectory(dir.resolve("work"));
            for (Map.Entry<Path, String> t : texts.entrySet()) {
                Path file = work.resolve(t.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, t.getValue(), StandardCharsets.UTF_8);
            }
            Path config = configFile != null ? configFile : Files.writeString(dir.resolve("oxfmtrc.json"), json);
            Path ignore = Files.writeString(dir.resolve("ignore"), "");
            List<String> command = new ArrayList<>(
                    List.of(program.toString(), "--config=" + config, "--ignore-path=" + ignore, "--threads=1")
            );
            for (Path file : texts.keySet()) command.add(file.toString());
            Process p = new ProcessBuilder(command)
                    .directory(work.toFile())
                    .redirectErrorStream(true)
                    .start();
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0) throw failure(name, out.strip());
            Map<Path, String> formatted = new LinkedHashMap<>();
            for (Path file : texts.keySet())
                formatted.put(file, Files.readString(work.resolve(file), StandardCharsets.UTF_8));
            return formatted;
        } finally {
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path f : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
            } catch (IOException ignored) {
            }
        }
    }

    private static RuntimeException failure(String name, String out) {
        if (out.contains("Expected at least one target file"))
            return new FormatException("oxfmt does not format files like " + name);
        Matcher m = POSITION.matcher(out);
        if (m.find()) {
            String message = out.lines().findFirst().orElse("").strip();
            if (message.startsWith("x ") || message.startsWith("× ")) message = message.substring(2);
            return new SpotlessSteps.SyntaxError(
                    message.isEmpty() ? "oxfmt could not parse the file" : message,
                    Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2))
            );
        }
        return new FormatException("oxfmt failed on " + name + ": " + (out.isEmpty() ? "no output" : out));
    }
}
