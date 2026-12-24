package dev.jpm.format;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The {@code gofumpt} step: <a href="https://github.com/mvdan/gofumpt">gofumpt</a>, which formats Go as gofmt does, and
 * more strictly where gofmt leaves a choice (ADR 0009). gofmt itself only comes with the Go toolchain. It has no settings.
 */
final class Gofumpt {
    static final String VERSION = "0.12.0";

    /**
     * gofumpt's release files, from {@code https://github.com/mvdan/gofumpt/releases/tag/v0.12.0}. They are the programs
     * themselves, not archives; there is none for Windows on arm64.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "gofumpt",
            VERSION,
            "https://github.com/mvdan/gofumpt/releases/download/v" + VERSION + "/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "gofumpt_v0.12.0_linux_amd64",
                            "3bc4fcad497439918f5f56d4987de4709a99da0a355e6bec13a7278532b01d38",
                            "gofumpt_v0.12.0_linux_amd64"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "gofumpt_v0.12.0_linux_arm64",
                            "4322f081241ab0618356aa5921a8c110e4c7acfc17175cc15dc57b2f4a4b652d",
                            "gofumpt_v0.12.0_linux_arm64"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "gofumpt_v0.12.0_darwin_amd64",
                            "1d3626892a321aca96a891696eaecb8f68e69e90582c2b55672d5ca210fd5fa8",
                            "gofumpt_v0.12.0_darwin_amd64"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "gofumpt_v0.12.0_darwin_arm64",
                            "1a3e325b956ed12c21031d9e13382bd51a4fabb57de8d40428819b9583c3cfb9",
                            "gofumpt_v0.12.0_darwin_arm64"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "gofumpt_v0.12.0_windows_amd64.exe",
                            "66bd679908b64864fc85417e7ea01148774b477364b9a02ab1c194333a55c997",
                            "gofumpt_v0.12.0_windows_amd64.exe"
                    )
            )
    );

    private Gofumpt() {
    }

    /**
     * The step, running the binary {@code binary} supplies; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(Supplier<Path> binary) {
        return (text, file) -> NativeTools.filter(
                "gofumpt",
                binary.get(),
                List.of(),
                text,
                file.getName(),
                NativeTools.AT_FILE
        );
    }
}
