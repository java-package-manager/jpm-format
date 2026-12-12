package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The {@code oxfmt} step: <a href="https://oxc.rs/docs/guide/usage/formatter/">oxfmt</a>'s standalone binary, which
 * formats Markdown, JavaScript, TypeScript, CSS, HTML, GraphQL and more without Node (ADR 0009). The binary has no
 * standard input mode, so each file is written to a folder of its own, formatted there in place with a config
 * jpm-format writes, and read back.
 *
 * <p>jpm-format's defaults ({@link #DEFAULTS}) under the step's {@code "options"}: {@code embeddedLanguageFormatting}
 * is {@code "off"}, so code blocks and YAML front matter in Markdown stay as written. {@code "config"} names an oxfmt
 * config file in the project to use instead.
 */
final class Oxfmt {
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
                    "linux-x64", new NativeTools.Asset("oxfmt-x86_64-unknown-linux-musl.tar.gz",
                            "78f20c52eb6ba580fe856c7aef8a8f4778971137a315c6338e9b271e437d9579", "oxfmt-x86_64-unknown-linux-musl"),
                    "linux-arm64", new NativeTools.Asset("oxfmt-aarch64-unknown-linux-musl.tar.gz",
                            "f0f95c0c93e498eda6455ac73a96266b6db5d54d05f2e1e4010736f8b7537b24", "oxfmt-aarch64-unknown-linux-musl"),
                    "macos-x64", new NativeTools.Asset("oxfmt-x86_64-apple-darwin.tar.gz",
                            "f024ea7e6137012938af8253cca16e0ae6bc7cac710c018d6b48c67f263881cb", "oxfmt-x86_64-apple-darwin"),
                    "macos-arm64", new NativeTools.Asset("oxfmt-aarch64-apple-darwin.tar.gz",
                            "cf2e332a6b53b981ca48e568c9f3891dc607d6dec1e60cb1b7a5404f68b89866", "oxfmt-aarch64-apple-darwin"),
                    "windows-x64", new NativeTools.Asset("oxfmt-x86_64-pc-windows-msvc.zip",
                            "526ed71867d29e5cc6548872a19576fa7d37b65e2c181628a923ad36d75a4b62", "oxfmt-x86_64-pc-windows-msvc.exe"),
                    "windows-arm64", new NativeTools.Asset("oxfmt-aarch64-pc-windows-msvc.zip",
                            "42ab816284cd3a748c96eb11d2d786f64dd6ee2ebcf4a598e165a84d78f50870", "oxfmt-aarch64-pc-windows-msvc.exe")));

    /**
     * The oxfmt options jpm-format sets, under the step's own.
     */
    static final Map<String, Object> DEFAULTS = Map.of("embeddedLanguageFormatting", "off");

    private static final Pattern POSITION = Pattern.compile("\\[[^\\]\\n]*:(\\d+):(\\d+)]");

    private Oxfmt() {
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
        Path own = configFile;
        return (text, file) -> format(binary.get(), own, json, text, file.getName());
    }

    /**
     * Formats {@code text} as a file named {@code name}, with the config file {@code configFile} or else the config
     * {@code json}.
     */
    static String format(Path binary, Path configFile, String json, String text, String name)
            throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("jpm-format-oxfmt-");
        try {
            Path work = Files.createDirectory(dir.resolve("file"));
            Path file = work.resolve(name);
            Files.writeString(file, text, StandardCharsets.UTF_8);
            Path config = configFile != null ? configFile : Files.writeString(dir.resolve("oxfmtrc.json"), json);
            Path ignore = Files.writeString(dir.resolve("ignore"), "");
            Process p = new ProcessBuilder(binary.toString(), "--config=" + config, "--ignore-path=" + ignore, "--threads=1", name)
                    .directory(work.toFile())
                    .redirectErrorStream(true)
                    .start();
            p.getOutputStream().close();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            if (code != 0) throw failure(name, out.strip());
            return Files.readString(file, StandardCharsets.UTF_8);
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
            return new SpotlessSteps.SyntaxError(message.isEmpty() ? "oxfmt could not parse the file" : message,
                    Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        }
        return new FormatException("oxfmt failed on " + name + ": " + (out.isEmpty() ? "no output" : out));
    }
}
