package dev.jpm.format;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The {@code biome} step: <a href="https://biomejs.dev/formatter/">Biome</a>'s formatter for JavaScript, TypeScript, JSX,
 * JSON, CSS and GraphQL (ADR 0009). It runs in an empty folder, so the project's {@code biome.json} is only read when
 * {@code "config"} names it; {@code "options"} is what such a file would have.
 */
final class Biome {
    static final String VERSION = "2.6.12";

    /**
     * Biome's release files, from the tag {@code @biomejs/biome@2.6.12} of {@code https://github.com/biomejs/biome}. They
     * are the programs themselves, not archives; Linux takes the static musl builds.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "biome",
            VERSION,
            "https://github.com/biomejs/biome/releases/download/%40biomejs%2Fbiome%40" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "biome-linux-x64-musl",
                            "dea43130fb7ac4e1e9621b1d351b24eaf3edd2d93ead8ed0f979a829495404aa",
                            "biome-linux-x64-musl"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "biome-linux-arm64-musl",
                            "2007083abcbb83453f8c3c9c9e31441741863b1f5167588e542b92425a9f1af7",
                            "biome-linux-arm64-musl"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "biome-darwin-x64",
                            "1212a6891e8437f231862df52036447e2e91315cfa2adc8e6f8905205bdd7c5d",
                            "biome-darwin-x64"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "biome-darwin-arm64",
                            "5cbf5433d99a00f836d6082067acd1d39a973a12fb726617e4e28756ad0d93ff",
                            "biome-darwin-arm64"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "biome-win32-x64.exe",
                            "4079a3bdc2b0eac898ac626831b779bd8547236a10cbbbe2138a005b2e9f3ecd",
                            "biome-win32-x64.exe"
                    ),
                    "windows-arm64",
                    new NativeTools.Asset(
                            "biome-win32-arm64.exe",
                            "e142f515dc5fa87abb97a115b12e593dd651a73456dfd3b7a2b38271f392e61b",
                            "biome-win32-arm64.exe"
                    )
            )
    );

    private static final Pattern ERROR = Pattern.compile(
            ":(?<line>\\d+):(?<column>\\d+) parse .*\\R\\s*[×x] (?<message>.+)"
    );

    private Biome() {
    }

    /**
     * The step, running the binary {@code binary} supplies; it is asked for on the first file. {@code config} is a
     * config file, and {@code options} what one would have; at most one of them is not null.
     */
    static SpotlessSteps.Fn fn(Path config, Map<?, ?> options, Supplier<Path> binary) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("root", true);
        if (options != null) options.forEach((k, v) -> json.put(String.valueOf(k), v));
        String own = Json.write(json);
        return (text, file) -> {
            Path program = binary.get();
            Path made = config == null ? Files.createTempFile("jpm-format-biome-", ".json") : null;
            try {
                if (made != null) Files.writeString(made, own);
                return NativeTools.filter(
                        "biome",
                        program,
                        List.of(
                                "format",
                                "--colors=off",
                                "--config-path=" + (made == null ? config : made),
                                "--stdin-file-path=" + file.getName()
                        ),
                        text,
                        file.getName(),
                        ERROR
                );
            } finally {
                if (made != null) Files.deleteIfExists(made);
            }
        };
    }
}
