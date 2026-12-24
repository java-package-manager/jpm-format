package dev.jpm.format;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The {@code ruff} step: <a href="https://docs.astral.sh/ruff/formatter/">ruff format</a>, which formats Python as Black
 * does (ADR 0009). The project's {@code pyproject.toml} or {@code ruff.toml} is only read when {@code "config"} names it.
 */
final class Ruff {
    static final String VERSION = "0.17.8";

    /**
     * ruff's release files, from {@code https://github.com/astral-sh/ruff/releases/tag/0.17.8}, with the SHA-256 of the
     * {@code .sha256} file beside each. Linux takes the static musl builds.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "ruff",
            VERSION,
            "https://github.com/astral-sh/ruff/releases/download/" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "ruff-x86_64-unknown-linux-musl.tar.gz",
                            "fdd7fac9ac7658db5c045c6683438e08e3f524f9bad68ed7e898b96e3915b96e",
                            "ruff-x86_64-unknown-linux-musl/ruff"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "ruff-aarch64-unknown-linux-musl.tar.gz",
                            "4c2f3c40d424e66fb888fad9b4fdae1f08459f45ddd09bb5b517cbdeac41e2aa",
                            "ruff-aarch64-unknown-linux-musl/ruff"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "ruff-x86_64-apple-darwin.tar.gz",
                            "5e195932481573e33ff329a081bf115d0f6aa551d81375810e6a23dcdedf6fb4",
                            "ruff-x86_64-apple-darwin/ruff"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "ruff-aarch64-apple-darwin.tar.gz",
                            "4a03725c823daa642e533db3a50b8d76b11149626ec39b0bcc1ad4b356704f5b",
                            "ruff-aarch64-apple-darwin/ruff"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "ruff-x86_64-pc-windows-msvc.zip",
                            "ed862f3aa59beac013c20006dc283b2b8db9ffe2eae04d2fbe36e2ada9c2bed0",
                            "ruff.exe"
                    ),
                    "windows-arm64",
                    new NativeTools.Asset(
                            "ruff-aarch64-pc-windows-msvc.zip",
                            "fddc23e264ebc264a3cb9bd756de5790aebf207537a21c29b135e8895dedf6b3",
                            "ruff.exe"
                    )
            )
    );

    private Ruff() {
    }

    /**
     * The step, running the binary {@code binary} supplies with the config file {@code config}, or ruff's defaults
     * without one; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(Path config, Supplier<Path> binary) {
        return (text, file) -> NativeTools.filter(
                "ruff",
                binary.get(),
                List.of(
                        "format",
                        "--no-cache",
                        config == null ? "--isolated" : "--config=" + config,
                        "--stdin-filename=" + file.getName(),
                        "-"
                ),
                text,
                file.getName(),
                NativeTools.AT_FILE
        );
    }
}
