package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code shell} step: <a href="https://github.com/mvdan/sh">shfmt</a>, which formats shell scripts (ADR 0009). It
 * reads the script from its standard input; the file's name and its {@code #!} line tell it the dialect. The indent is
 * always passed, and with any formatting option shfmt reads no {@code .editorconfig}, so the output depends only on
 * jpm-format's config.
 */
final class Shfmt {
    static final String VERSION = "3.15.0";

    /**
     * shfmt's release files, from {@code https://github.com/mvdan/sh/releases/tag/v3.15.0}, with the SHA-256 GitHub
     * lists for each. They are the programs themselves, not archives; there is none for Windows on arm64.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "shfmt",
            VERSION,
            "https://github.com/mvdan/sh/releases/download/v" + VERSION + "/",
            Map.of(
                    "linux-x64", asset("linux_amd64", "f2492d84c0608cccadabf7b1f94f0b669352f17c5d19ecac5f1418b6835f5e41"),
                    "linux-arm64", asset("linux_arm64", "80d76b688845a088c186a33842ab92678de473535e8c4a52a8777d0c69bd435a"),
                    "macos-x64", asset("darwin_amd64", "443074cbeda9421d3733e33f2600f918f92a0e3386dfd012379a7c933f06e89d"),
                    "macos-arm64", asset("darwin_arm64", "f47c095e05b61181986ae2043ff5025b6b7232ac194a75f519ab3f8e364653a9"),
                    "windows-x64", asset("windows_amd64.exe", "78a8d36b2e43fb791f47e34a8185f0252da0111dba89f86bc66482d0815859a5")));

    private static final Pattern POSITION = Pattern.compile(":(\\d+):(\\d+): (.+)");

    private Shfmt() {
    }

    private static NativeTools.Asset asset(String platform, String sha256) {
        String file = "shfmt_v" + VERSION + "_" + platform;
        return new NativeTools.Asset(file, sha256, file);
    }

    /**
     * The step, running the binary {@code binary} supplies with {@code flags}; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(List<String> flags, Supplier<Path> binary) {
        return (text, file) -> format(binary.get(), flags, text, file.getName());
    }

    private static String format(Path binary, List<String> flags, String text, String name)
            throws IOException, InterruptedException {
        Path in = Files.createTempFile("jpm-format-shfmt-", ".sh");
        try {
            Files.writeString(in, text, StandardCharsets.UTF_8);
            List<String> command = new ArrayList<>(List.of(binary.toString()));
            command.addAll(flags);
            command.addAll(List.of("--filename=" + name, "-"));
            Process p = new ProcessBuilder(command).redirectInput(in.toFile()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p.waitFor() == 0) return out;
            Matcher m = POSITION.matcher(out);
            if (m.find()) {
                throw new SpotlessSteps.SyntaxError(m.group(3).strip(), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            }
            throw new FormatException("shfmt failed on " + name + ": " + (out.isBlank() ? "no output" : out.strip()));
        } finally {
            Files.deleteIfExists(in);
        }
    }
}
