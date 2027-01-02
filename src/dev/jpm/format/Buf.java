package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The {@code buf} step: <a href="https://buf.build/docs/format/">buf format</a>, which formats Protobuf files (ADR
 * 0009). It has no settings. The file is formatted as a copy in a temporary folder, so no {@code buf.yaml} is read.
 */
final class Buf {
    static final String VERSION = "1.76.0";

    /**
     * buf's release files, from {@code https://github.com/bufbuild/buf/releases/tag/v1.76.0}, with the SHA-256 GitHub
     * lists for each. They are the programs themselves, not archives.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "buf",
            VERSION,
            "https://github.com/bufbuild/buf/releases/download/v" + VERSION + "/",
            Map.of(
                    "linux-x64", asset("Linux-x86_64",
                            "a5207dc47826c273d84ce310b803e802c44d5de7d00e999ab3f240905696a0b8"),
                    "linux-arm64", asset("Linux-aarch64",
                            "fdb1d5ab6aedbc5b87974e6266ac45c34335fc68675682809871185d0df8ed49"),
                    "macos-x64", asset("Darwin-x86_64",
                            "53ebb24b13a1d9073c1b0880d4becf506409188d5a7292c1b093c5fc51e2c4a6"),
                    "macos-arm64", asset("Darwin-arm64",
                            "e911a56bc976944429e4435e754a7bcd2431354e797be622eeed891611f2664c"),
                    "windows-x64", asset("Windows-x86_64.exe",
                            "afa9d3ec29d0cfe48b6e93470b77391fe2416c24ed6428a39840fe55f1361a74"),
                    "windows-arm64", asset("Windows-arm64.exe",
                            "69fdda804a9d1cd350a40aaa7e5a946ccc8f0745057e10b22c2fcdb72909982b")
            )
    );

    private Buf() {
    }

    private static NativeTools.Asset asset(String platform, String sha256) {
        return new NativeTools.Asset("buf-" + platform, sha256, "buf-" + platform);
    }

    /**
     * The step, running the binary {@code binary} supplies; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(Supplier<Path> binary) {
        return (text, file) -> format(binary.get(), text, file.getName());
    }

    private static String format(Path binary, String text, String name) throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("jpm-format-buf-");
        Path file = dir.resolve(name);
        try {
            Files.writeString(file, text, StandardCharsets.UTF_8);
            return NativeTools.output(
                    "buf",
                    new ProcessBuilder(binary.toString(), "format", name).directory(dir.toFile()),
                    name
            );
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }
}
