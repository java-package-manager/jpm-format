package dev.jpm.format;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The {@code clangFormat} step: <a href="https://clang.llvm.org/docs/ClangFormat.html">clang-format</a>, for C, C++,
 * Objective-C and the other languages it knows by a file's name (ADR 0009). The project's {@code .clang-format} is only
 * read when {@code "config"} names it.
 */
final class ClangFormat {
    static final String VERSION = "23.1.8";

    /**
     * clang-format from the wheels of {@code https://pypi.org/project/clang-format/23.1.8/}, which are zip files, with the
     * SHA-256 PyPI lists for each: LLVM's own releases only have it in archives of the whole toolchain. The Linux
     * builds need glibc 2.28 or newer.
     */
    static final NativeTools.Tool TOOL = new NativeTools.Tool(
            "clang-format",
            VERSION,
            "https://files.pythonhosted.org/packages/",
            Map.of(
                    "linux-x64",
                    new NativeTools.Asset(
                            "1f/59/7b2f54f5ea4a46f6b89d9d514070202b5b75a7f7ca4c3da29376c1545bc3/clang_format-23.1.8-py2.py3-none-manylinux_2_27_x86_64.manylinux_2_28_x86_64.whl",
                            "c19d177badee30701cdfc7d943102a806bf8455bd5061efda2082f68752ef843",
                            "clang_format/data/bin/clang-format"
                    ),
                    "linux-arm64",
                    new NativeTools.Asset(
                            "d5/c0/7d76834f44f2fbad0f71be3a8e97ce18b6b21b98878397b064d167721658/clang_format-23.1.8-py2.py3-none-manylinux_2_26_aarch64.manylinux_2_28_aarch64.whl",
                            "295ee5bbfbf2b6f7746656a424d78fbe9131bcd66939c686b4c0fdf790d618f5",
                            "clang_format/data/bin/clang-format"
                    ),
                    "macos-x64",
                    new NativeTools.Asset(
                            "b3/47/8878417bdf899c2c857ae7c355b3a3c872f25dbf3dd736f54b5921d80e7c/clang_format-23.1.8-py2.py3-none-macosx_10_9_x86_64.whl",
                            "ada3873a68da6f65e04727427c3bf3e4f46f5f22954716f1cf3b15ebfd58a321",
                            "clang_format/data/bin/clang-format"
                    ),
                    "macos-arm64",
                    new NativeTools.Asset(
                            "0b/89/ccf3e3ae9069052af3e4a5e464d473b94900cf4b287d60489e485d4a73b5/clang_format-23.1.8-py2.py3-none-macosx_11_0_arm64.whl",
                            "d2cf4a9b154dbd47f7524b534e2886a1e4b51f098257aac90a6e859155f08e83",
                            "clang_format/data/bin/clang-format"
                    ),
                    "windows-x64",
                    new NativeTools.Asset(
                            "8a/e1/810fcf95de967f8c47a9bdbc0f40193da8f18682d330a4f808f9e6d7c177/clang_format-23.1.8-py2.py3-none-win_amd64.whl",
                            "3d78c191de383c77c5e43d7405e15a2851220a1e2b99fb8626033612556d35f7",
                            "clang_format/data/bin/clang-format.exe"
                    ),
                    "windows-arm64",
                    new NativeTools.Asset(
                            "c5/51/c8c63f50744e9fab00d38a9bcbc542eab436004e6f138ddaa4b7054f4b27/clang_format-23.1.8-py2.py3-none-win_arm64.whl",
                            "ebd4830a8c4c635ba2393be94d0c2dfe0e37865244489ca3e6d358c49dd8c95d",
                            "clang_format/data/bin/clang-format.exe"
                    )
            )
    );

    private ClangFormat() {
    }

    /**
     * The step, running the binary {@code binary} supplies with the config file {@code config}, else the style named
     * {@code style}; it is asked for on the first file.
     */
    static SpotlessSteps.Fn fn(Path config, String style, Supplier<Path> binary) {
        return (text, file) -> NativeTools.filter(
                "clang-format",
                binary.get(),
                List.of(
                        "--style=" + (config == null ? style : "file:" + config),
                        "--fallback-style=none",
                        "--assume-filename=" + file.getName()
                ),
                text,
                file.getName(),
                NativeTools.AT_FILE
        );
    }
}
