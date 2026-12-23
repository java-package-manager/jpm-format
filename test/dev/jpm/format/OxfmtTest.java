package dev.jpm.format;

import dev.jpm.format.api.Finding;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code oxfmt} step, the Markdown default: with a fake oxfmt in the tool cache, with none to be had, and (tagged
 * {@code live}, only with {@code JPM_FORMAT_LIVE=1}) with the real binary downloaded from its release.
 */
class OxfmtTest {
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

    /**
     * An oxfmt that upper-cases the files it is given, writes how many they were to {@code runs}, keeps the config it was given in {@code config.json}, and
     * fails as oxfmt does on a file that contains {@code SYNTAX}.
     */
    private void fakeOxfmt() throws IOException {
        NativeTools.home = dir.resolve("tools");
        NativeTools.platform = "linux-x64";
        Path bin = Files.createDirectories(dir.resolve("tools/oxfmt/" + Oxfmt.VERSION + "-linux-x64")).resolve("oxfmt");
        Files.writeString(
                bin,
                """
                        #!/bin/sh
                        cp "${1#--config=}" '%s'
                        code=0
                        n=0
                        for f; do
                          case $f in --*) continue;; esac
                          n=$((n + 1))
                          if grep -q SYNTAX "$f"; then
                            printf '  x Unexpected token\\n   ,-[%%s:2:3]\\n' "$f"
                            code=2
                          else
                            tr a-z A-Z < "$f" > "$f.out" && mv "$f.out" "$f"
                          fi
                        done
                        echo $n >> '%s'
                        exit $code
                        """.formatted(
                        dir.resolve("config.json"),
                        dir.resolve("runs")
                )
        );
        assertTrue(bin.toFile().setExecutable(true));
    }

    @Test
    void markdownIsFormattedByOxfmtByDefault() {
        assertEquals(
                List.of("oxfmt"),
                SpotlessSteps.stepsFor(List.of(), "README.md")
                        .stream()
                        .map(SpotlessSteps.Step::name)
                        .toList()
        );
        assertEquals(
                List.of("oxfmt"),
                SpotlessSteps.stepsFor(List.of(), "docs/a.markdown")
                        .stream()
                        .map(SpotlessSteps.Step::name)
                        .toList()
        );
        assertEquals(List.of(), SpotlessSteps.stepsFor(List.of(), "app.js"), "JavaScript only with a \"files\" entry");
        assertThrows(
                FormatException.class,
                () -> SpotlessSteps.parse(List.of(Map.of("include", List.of("*.md"), "steps", List.of("flexmark"))))
        );
        assertThrows(
                FormatException.class,
                () -> SpotlessSteps.parse(List.of(Map.of("include", List.of("*.md"), "steps", List.of("oxfmt@0.1.0"))))
        );
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void oxfmtFormatsWithJpmFormatsDefaultsUnderTheStepsOptions() throws IOException {
        fakeOxfmt();
        Files.writeString(dir.resolve("jpm-format.jsonc"), """
                { "files": [ { "include": ["web/**/*.ts"], "steps": [{ "step": "oxfmt", "options": { "printWidth": 120 } }] } ] }
                """);
        Workspace ws = open();
        assertEquals("# HI\r\nTEXT\r\n", ws.engine.run("README.md", "# hi\r\ntext\r\n", Engine.Mode.FORMAT).output());
        assertEquals(
                "{\"embeddedLanguageFormatting\":\"off\"}",
                Files.readString(dir.resolve("config.json")).replace(" ", "")
        );
        Engine.Result check = ws.engine.run("docs/a.md", "# a\n", Engine.Mode.CHECK);
        assertEquals(List.of("Not formatted by oxfmt"), check.findings().stream().map(Finding::message).toList());
        assertFalse(check.partial());
        assertEquals("LET X = 1\n", ws.engine.run("web/src/a.ts", "let x = 1\n", Engine.Mode.FORMAT).output());
        assertEquals(
                "{\"embeddedLanguageFormatting\":\"off\",\"printWidth\":120}",
                Files.readString(dir.resolve("config.json")).replace(" ", "")
        );
        assertEquals(List.of(), warnings);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void yamlAndTomlAreFormattedByOxfmtWithTheirSectionsAsOxfmtOptions() throws IOException {
        fakeOxfmt();
        for (String f : new String[]{"a.yml", "b.yaml", "libs.versions.toml"}) {
            assertEquals(
                    List.of(f.endsWith(".toml") ? "toml" : "yaml"),
                    SpotlessSteps.stepsFor(List.of(), f).stream().map(SpotlessSteps.Step::name).toList()
            );
        }
        Workspace plain = open();
        assertEquals("A: 1\n", plain.engine.run("a.yml", "a: 1\n", Engine.Mode.FORMAT).output());
        assertEquals(
                "{\"embeddedLanguageFormatting\":\"off\"}",
                Files.readString(dir.resolve("config.json")).replace(" ", ""),
                "no section: oxfmt's defaults"
        );
        Files.writeString(dir.resolve("jpm-format.jsonc"), """
                { "default": { "lineWidth": 90 }, "toml": { "indentWidth": 4, "useTabs": true } }
                """);
        Workspace ws = open();
        assertEquals("X = 1\n", ws.engine.run("libs.versions.toml", "x = 1\n", Engine.Mode.FORMAT).output());
        assertEquals(
                "{\"embeddedLanguageFormatting\":\"off\",\"tabWidth\":4,\"printWidth\":90,\"useTabs\":true}",
                Files.readString(dir.resolve("config.json")).replace(" ", "")
        );
        Files.writeString(dir.resolve("jpm-format.jsonc"), "{ \"yaml\": { \"maxBlankLines\": 1 } }");
        assertTrue(
                assertThrows(FormatException.class, this::open).getMessage().contains("unknown key \"maxBlankLines\"")
        );
        assertEquals(List.of(), warnings);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aFileOxfmtCannotParseIsASyntaxError() throws IOException {
        fakeOxfmt();
        Engine.Result r = open().engine.run("README.md", "# a\nSYNTAX here\n", Engine.Mode.FORMAT);
        assertTrue(r.syntaxError());
        assertEquals("# a\nSYNTAX here\n", r.output());
        Finding f = r.findings().getFirst();
        assertEquals(Registry.PARSE_ERROR, f.rule());
        assertEquals("oxfmt: Unexpected token", f.message());
        assertEquals(2, f.line());
        assertEquals(3, f.column());
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void manyFilesAreFormattedInOneRunAndOneByOneWhenThatFails() throws IOException {
        fakeOxfmt();
        List<Map.Entry<String, String>> files = List.of(
                Map.entry("README.md", "# a\r\n"),
                Map.entry("docs/README.md", "# b\n"),
                Map.entry("a.yml", "c: 1\n"),
                Map.entry("d.properties", "e=1\n")
        );
        assertEquals(
                List.of("# A\r\n", "# B\n", "C: 1\n", "e=1\n"),
                open()
                        .engine.runAll(files, Engine.Mode.FORMAT)
                        .stream()
                        .map(Engine.Result::output)
                        .toList()
        );
        assertEquals(
                "2\n1\n",
                Files.readString(dir.resolve("runs")),
                "both README.md in one run, the YAML file in its own"
        );

        Files.delete(dir.resolve("runs"));
        List<Engine.Result> results = open().engine.runAll(
                List.of(Map.entry("a.md", "a\n"), Map.entry("b.md", "b\nSYNTAX\n"), Map.entry("c.md", "c\n")),
                Engine.Mode.FORMAT
        );
        assertEquals(List.of("A\n", "b\nSYNTAX\n", "C\n"), results.stream().map(Engine.Result::output).toList());
        assertEquals(List.of(false, true, false), results.stream().map(Engine.Result::syntaxError).toList());
        assertEquals("3\n1\n1\n1\n", Files.readString(dir.resolve("runs")));
        assertEquals(List.of(), warnings);
    }

    @Test
    void filesOxfmtFormatsAlikeAreInOneChunk() throws IOException {
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 20; i++) files.add(Files.writeString(dir.resolve("a" + i + ".md"), "a\n"));
        files.add(Files.writeString(dir.resolve("a.yml"), "a: 1\n"));
        files.add(Files.writeString(dir.resolve("a.properties"), "a=1\n"));
        files.add(Files.writeString(dir.resolve("A.java"), "class A {}\n"));
        List<List<Path>> chunks = Main.chunks(open(), files, 4);
        assertEquals(List.of(1, 1, 1, 6, 7, 7), chunks.stream().map(List::size).sorted().toList());
        assertEquals(files.size(), chunks.stream().flatMap(List::stream).distinct().count());
    }

    @Test
    void withoutOxfmtMarkdownIsLeftAsItIsWithOneWarning() {
        NativeTools.home = dir.resolve("tools");
        NativeTools.platform = null;
        Workspace ws = open();
        String text = "Title\n=====\n* a\n";
        Engine.Result check = ws.engine.run("README.md", text, Engine.Mode.CHECK);
        assertEquals(List.of(), check.findings(), "no difference is reported for a formatter that did not run");
        assertTrue(check.partial());
        Engine.Result fmt = ws.engine.run("docs/b.md", text, Engine.Mode.FORMAT);
        assertEquals(text, fmt.output());
        assertTrue(fmt.partial());
        ws.engine.runAll(List.of(Map.entry("a.md", text), Map.entry("b.md", text)), Engine.Mode.FORMAT)
                .forEach(r -> assertEquals(text, r.output()));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(
                warnings.getFirst().startsWith(
                        "oxfmt is not available, so files it formats are left as they are: oxfmt " + Oxfmt.VERSION
                                + " has no binary for "
                ),
                warnings.getFirst()
        );
    }

    @Test
    @Tag("live")
    @EnabledIfEnvironmentVariable(named = "JPM_FORMAT_LIVE", matches = "1")
    void theRealOxfmtKeepsFrontMatterAndCodeBlocks() throws IOException {
        NativeTools.home = dir.resolve("tools");
        String text = """
                ---
                title:   "Hello"
                tags: [a,   b]
                ---
                Heading
                =======
                * one
                * two

                ```java
                class A {   int x;
                      }
                ```

                | a | b |
                |---|:-:|
                | long cell | x |
                """;
        String out = open().engine.run("README.md", text, Engine.Mode.FORMAT).output();
        assertEquals("""
                ---
                title:   "Hello"
                tags: [a,   b]
                ---

                Heading
                =======

                - one
                - two

                ```java
                class A {   int x;
                      }
                ```

                | a         |  b  |
                | --------- | :-: |
                | long cell |  x  |
                """, out);
        assertEquals(List.of(), warnings);
    }
}
