package dev.jpm.format;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The {@code sqruff} step: <a href="https://github.com/quarylabs/sqruff">sqruff</a>, which formats SQL in the dialect it is
 * told (ADR 0009). Only its layout rules run, so keywords and names stay as written, unless {@code "config"} names a
 * config file with other rules. A file with something sqruff cannot parse is left as it is.
 */
final class Sqruff {
    static final String VERSION = "0.44.0";

    /**
     * sqruff's release files, from {@code https://github.com/quarylabs/sqruff/releases/tag/v0.44.0}. Linux takes the static
     * musl builds; there is none for Windows on arm64.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "sqruff",
            VERSION,
            "https://github.com/quarylabs/sqruff/releases/download/v" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "sqruff-linux-x86_64-musl.tar.gz",
                            "3d0dd223770e99fb17199c16327bdf15bf238261a001815aa172f140817d7e9a",
                            "sqruff"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "sqruff-linux-aarch64-musl.tar.gz",
                            "51f7be35efb9585aafd9240323792bedef7e5bd3dd48bcc686c7b7b60be4cc32",
                            "sqruff"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "sqruff-darwin-x86_64.tar.gz",
                            "ebc6c05781c2144cf581549ee9288138401a9df94162117d0d96554c23dbc7a7",
                            "sqruff"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "sqruff-darwin-aarch64.tar.gz",
                            "a4246a192080b9d9d6ef3a747fce3cba4daed42da3c80a097670cd4ed4c4fa41",
                            "sqruff"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "sqruff-windows-x86_64.zip",
                            "cc560417978ef4f170a84449b68b92f9bdfc990041728c8d724bf98ecce8725d",
                            "sqruff.exe"
                    )
            )
    );

    private static final Pattern ERROR = Pattern.compile(
            "(?m)^L: *(?<line>\\d+) \\| P: *(?<column>\\d+) \\| *(?:\\?{4}|LXR) \\| (?<message>.+)"
    );

    private Sqruff() {
    }

    /**
     * The step, running the binary {@code binary} supplies with the config file {@code config}, else one that has
     * {@code settings}; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(Path config, String settings, Supplier<Path> binary) {
        return (text, file) -> {
            Path program = binary.get();
            Path made = config == null ? Files.createTempFile("jpm-format-sqruff-", ".cfg") : null;
            try {
                if (made != null) Files.writeString(made, settings);
                return NativeTools.filter(
                        "sqruff",
                        program,
                        List.of(
                                "fix",
                                "--ignore-local-config",
                                "--config=" + (made == null ? config : made),
                                "--nocolor",
                                "-"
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

    /**
     * A sqruff config of the layout rules, for {@code dialect}, with lines of {@code lineWidth} and {@code indent} spaces.
     */
    static String settings(String dialect, int lineWidth, int indent) {
        return "[sqruff]\ndialect = " + dialect + "\nrules = layout\nmax_line_length = " + lineWidth
                + "\n\n[sqruff:indentation]\nindent_unit = space\ntab_space_size = " + indent + "\n";
    }
}
