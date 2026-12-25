package dev.jpm.format;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The {@code dockerfile} step: <a href="https://github.com/reteps/dockerfmt">dockerfmt</a>, which formats Dockerfiles and
 * the shell commands in them (ADR 0009). It runs in an empty folder and is passed every setting, so no
 * {@code .editorconfig} is read but by jpm-format itself (ADR 0013).
 */
final class Dockerfmt {
    static final String VERSION = "1.0.0";

    /**
     * dockerfmt's release files, from {@code https://github.com/reteps/dockerfmt/releases/tag/v1.0.0}. There are none for
     * Windows.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "dockerfmt",
            VERSION,
            "https://github.com/reteps/dockerfmt/releases/download/v" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "dockerfmt-v1.0.0-linux-amd64.tar.gz",
                            "da0cd8bbb3f1b6cdbe0bc16d4e762ffb2351a69eb259d84a7ddc35bcf156e1f7",
                            "dockerfmt"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "dockerfmt-v1.0.0-linux-arm64.tar.gz",
                            "fb361d10597b998766c72db47c4a70350832860571bb772a8b8cfc780377b7c9",
                            "dockerfmt"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "dockerfmt-v1.0.0-darwin-amd64.tar.gz",
                            "a0d6dc8d1b9bbb65a54b4070a18c33396896b325639e7a4baf11fb90f2a7d972",
                            "dockerfmt"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "dockerfmt-v1.0.0-darwin-arm64.tar.gz",
                            "69239cf26188c206def08f2b9867da63af53336224f58faf05eb4df3562e5467",
                            "dockerfmt"
                    )
            )
    );

    private static final Pattern ERROR = Pattern.compile("line (?<line>\\d+): (?<message>.+)");

    private Dockerfmt() {
    }

    /**
     * The step, running the binary {@code binary} supplies with {@code flags}; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(List<String> flags, Supplier<Path> binary) {
        return (text, file) -> {
            List<String> args = new ArrayList<>(flags);
            args.add("--newline");
            return NativeTools.filter("dockerfmt", binary.get(), args, text, file.getName(), ERROR);
        };
    }
}
