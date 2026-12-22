package dev.jpm.format;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code shell} step, the default of shell scripts: with a fake shfmt in the tool cache, with none to be had, and
 * (tagged {@code live}, only with {@code JPM_FORMAT_LIVE=1}) with the real binary downloaded from its release.
 */
class ShfmtTest {
    @TempDir
    Path dir;

    private final Path home0 = NativeTools.home;
    private final String platform0 = NativeTools.platform;
    private final List<String> warnings = new ArrayList<>();

    @AfterEach
    void restore() {
        NativeTools.home = home0;
        NativeTools.platform = platform0;
        NativeTools.reset();
    }

    private Workspace open() {
        return Workspace.open(dir, Project.untyped(dir, "test"), false, warnings::add);
    }

    @Test
    void shellScriptsAreFormattedByDefaultButNotScriptsWithoutAnExtension() {
        for (String f : new String[]{"run.sh", "bin/run.bash"}) {
            assertEquals(List.of("shell"), SpotlessSteps.stepsFor(List.of(), f).stream().map(SpotlessSteps.Step::name).toList());
        }
        assertEquals(List.of(), SpotlessSteps.stepsFor(List.of(), "gradlew"), "a wrapper script is not the project's own");
    }

    @Test
    void theSettingsAreShfmtsFlags() {
        assertEquals(List.of("--indent=2"), SpotlessSteps.shfmtFlags(new SpotlessSteps.Step("shell", null, Map.of())));
        assertEquals(List.of("--indent=0", "--binary-next-line", "--case-indent", "--space-redirects"),
                SpotlessSteps.shfmtFlags(new SpotlessSteps.Step("shell", null, Map.of("indent", 4, "useTabs", true,
                        "binaryNextLine", true, "caseIndent", true, "spaceRedirects", true))));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void scriptsGoThroughShfmtAndItsErrorsAreSyntaxErrors() throws IOException {
        NativeTools.home = dir.resolve("tools");
        NativeTools.platform = "linux-x64";
        Path bin = Files.createDirectories(dir.resolve("tools/shfmt/" + Shfmt.VERSION + "-linux-x64")).resolve("shfmt");
        Files.writeString(bin, """
                #!/bin/sh
                in=$(cat)
                case $in in
                  *SYNTAX*) echo "a.sh:2:3: not a statement" >&2; exit 1 ;;
                esac
                echo "$@: $in"
                """);
        assertTrue(bin.toFile().setExecutable(true));
        Files.writeString(dir.resolve("jpm-format.jsonc"), """
                { "default": { "indentWidth": 4 }, "shell": { "caseIndent": true } }
                """);
        Workspace ws = open();
        assertEquals("--indent=4 --case-indent --filename=a.sh -: x\r\n", ws.engine.run("bin/a.sh", "x\r\n", Engine.Mode.FORMAT).output());
        Engine.Result r = ws.engine.run("a.sh", "x\n  SYNTAX\n", Engine.Mode.FORMAT);
        assertTrue(r.syntaxError());
        assertEquals("shell: not a statement", r.findings().getFirst().message());
        assertEquals(2, r.findings().getFirst().line());
        assertEquals(3, r.findings().getFirst().column());
    }

    @Test
    void withoutShfmtScriptsAreLeftAsTheyAre() {
        NativeTools.home = dir.resolve("tools");
        NativeTools.platform = "windows-arm64";
        Engine.Result r = open().engine.run("a.sh", "if a; then\nb\nfi\n", Engine.Mode.FORMAT);
        assertEquals("if a; then\nb\nfi\n", r.output());
        assertTrue(r.partial());
        assertTrue(warnings.getFirst().startsWith("shell is not available, so files it formats are left as they are: shfmt "
                + Shfmt.VERSION + " has no binary for "), warnings.toString());
    }

    @Test
    void shfmtPinsItsBinaries() {
        assertEquals(Set.of("linux-x64", "linux-arm64", "macos-x64", "macos-arm64", "windows-x64"), Shfmt.TOOL.assets().keySet());
        for (NativeTools.Asset a : Shfmt.TOOL.assets().values()) {
            assertTrue(a.sha256().matches("[0-9a-f]{64}"), a.toString());
            assertEquals(a.archive(), a.binary());
        }
    }

    @Test
    @Tag("live")
    @EnabledIfEnvironmentVariable(named = "JPM_FORMAT_LIVE", matches = "1")
    void theRealShfmtReadsNoEditorConfig() throws IOException {
        NativeTools.home = dir.resolve("tools");
        Files.writeString(dir.resolve(".editorconfig"), "root = true\n[*]\nindent_style = space\nindent_size = 7\n");
        String out = open().engine.run("a.sh", """
                #!/bin/bash
                if a ; then
                x=(1   2)
                    cat >out <<EOF
                  kept
                EOF
                fi
                """, Engine.Mode.FORMAT).output();
        assertEquals("""
                #!/bin/bash
                if a; then
                  x=(1 2)
                  cat >out <<EOF
                  kept
                EOF
                fi
                """, out);
        Engine.Result bad = open().engine.run("b.sh", "a\nif\n", Engine.Mode.FORMAT);
        assertTrue(bad.syntaxError());
        assertEquals(2, bad.findings().getFirst().line());
        assertEquals(List.of(), warnings);
    }
}
