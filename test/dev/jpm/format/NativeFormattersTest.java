package dev.jpm.format;

import dev.jpm.format.api.Finding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The steps that hand a file to a native tool's standard input ({@code dockerfile}, {@code biome}, {@code ruff},
 * {@code gofumpt}, {@code clangFormat}, {@code sqruff}): with fake tools in the tool cache, and (tagged {@code live},
 * only with {@code JPM_FORMAT_LIVE=1}) with the real ones downloaded from their releases.
 */
class NativeFormattersTest {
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

    private static List<String> defaults(String file) {
        return SpotlessSteps.stepsFor(List.of(), file)
                .stream()
                .map(SpotlessSteps.Step::name)
                .toList();
    }

    @Test
    void dockerfilesAreFormattedByDefaultButNotTheirTemplates() {
        for (String f : List.of(
                "Dockerfile",
                "src/main/docker/Dockerfile.jvm",
                "Dockerfile.native-micro",
                "Containerfile",
                "app.Dockerfile",
                "docker/app.dockerfile"
        )) {
            assertEquals(List.of("dockerfile"), defaults(f), f);
        }
        for (String f : List.of(
                "Dockerfile.j2",
                "Dockerfile.dockerignore",
                "a/Dockerfile.tmpl",
                "MyDockerfile",
                "Dockerfile/a",
                "a.py",
                "a.go",
                "a.c",
                "a.sql",
                "a.ts"
        )) {
            assertEquals(List.of(), defaults(f), f);
        }
        assertEquals(List.of("oxfmt"), defaults("Dockerfile.md"));
        assertEquals(List.of("yaml"), defaults("Dockerfile.yml"));
    }

    @Test
    void theToolsPinTheirBinaries() {
        Set<String> all = Oxfmt.TOOL.assets().keySet();
        assertEquals(Set.of("linux-x64", "linux-arm64", "macos-x64", "macos-arm64"), Dockerfmt.TOOL.assets().keySet());
        Set<String> x64Windows = Set.of("linux-x64", "linux-arm64", "macos-x64", "macos-arm64", "windows-x64");
        assertEquals(x64Windows, Gofumpt.TOOL.assets().keySet());
        assertEquals(x64Windows, Sqruff.TOOL.assets().keySet());
        for (NativeTools.Tool t : List.of(Biome.TOOL, Ruff.TOOL, ClangFormat.TOOL))
            assertEquals(all, t.assets().keySet(), t.name());
        for (NativeTools.Tool t : List.of(
                Dockerfmt.TOOL,
                Biome.TOOL,
                Ruff.TOOL,
                Gofumpt.TOOL,
                ClangFormat.TOOL,
                Sqruff.TOOL
        )) {
            for (NativeTools.Asset a : t.assets().values())
                assertTrue(a.sha256().matches("[0-9a-f]{64}"), a.toString());
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void theSettingsReachTheTools() throws IOException {
        String echo = "#!/bin/sh\necho \"$(ls -A | wc -l | tr -d ' ') $@: $(cat)\"\n";
        fake(Dockerfmt.TOOL, echo);
        assertEquals("0 --indent=4 --space-redirects=false --newline: x\n", format("Dockerfile", "x\n"));
        config("{ \"default\": { \"indentWidth\": 2 }, \"dockerfile\": { \"spaceRedirects\": true } }");
        assertEquals("0 --indent=2 --space-redirects=true --newline: x\r\n", format("Dockerfile", "x\r\n"));
        config("{ \"dockerfile\": { \"useTabs\": true } }");
        assertEquals("0 --use-tabs --space-redirects=false --newline: x\n", format("Dockerfile", "x\n"));

        fake(Ruff.TOOL, echo);
        steps("\"ruff\"");
        assertEquals("0 format --no-cache --isolated --stdin-filename=a.py -: x\n", format("src/a.py", "x\n"));
        steps("{ \"step\": \"ruff\", \"config\": \"pyproject.toml\" }");
        assertEquals(
                "0 format --no-cache --config=" + dir.resolve("pyproject.toml").toAbsolutePath()
                        + " --stdin-filename=a.py -: x\n",
                format("a.py", "x\n")
        );

        fake(Gofumpt.TOOL, echo);
        steps("\"gofumpt\"");
        assertEquals("0 : x\n", format("a.go", "x\n"));

        fake(ClangFormat.TOOL, echo);
        steps("{ \"step\": \"clangFormat\", \"style\": \"Google\" }");
        assertEquals("0 --style=Google --fallback-style=none --assume-filename=a.c: x\n", format("a.c", "x\n"));

        String config = "#!/bin/sh\nfor a; do case $a in --config*=*) cat \"${a#*=}\";; esac; done; cat\n";
        fake(Biome.TOOL, config);
        steps("{ \"step\": \"biome\", \"options\": { \"formatter\": { \"lineWidth\": 100 } } }");
        assertEquals(
                "{\"root\":true,\"formatter\":{\"lineWidth\":100}}x\n",
                format("a.ts", "x\n").replaceAll("\\s+(?=[\"}{])", "").replace(": ", ":")
        );

        fake(Sqruff.TOOL, config);
        steps("{ \"step\": \"sqruff\", \"dialect\": \"postgres\", \"indent\": 2 }");
        assertEquals(Sqruff.settings("postgres", 120, 2) + "x\n", format("a.sql", "x\n"));
    }

    @Test
    void settingsThatExcludeEachOtherAreAnError() {
        for (String step : List.of(
                "{ \"step\": \"biome\", \"config\": \"biome.json\", \"options\": {} }",
                "{ \"step\": \"clangFormat\", \"config\": \".clang-format\", \"style\": \"LLVM\" }",
                "{ \"step\": \"sqruff\", \"config\": \".sqruff\", \"dialect\": \"mysql\" }",
                "{ \"step\": \"sqruff\", \"dialect\": \"a\\nb\" }"
        )) {
            assertThrows(FormatException.class, () -> {
                steps(step);
                format("a.x", "x\n");
            }, step);
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void whatAToolCannotParseIsASyntaxError() throws IOException {
        fake(Dockerfmt.TOOL, fails("dockerfmt: stdin: line 3: unterminated heredoc"));
        assertSyntaxError("Dockerfile", 3, 1, "dockerfile: unterminated heredoc");
        fake(Biome.TOOL, fails("/tmp/x/a.ts:1:7 parse ━━━━\n\n  × Expected an identifier.\n\n  > 1 │ const = {"));
        steps("\"biome\"");
        assertSyntaxError("a.ts", 1, 7, "biome: Expected an identifier.");
        fake(Ruff.TOOL, fails("error: Failed to parse a.py:2:7: Expected a parameter"));
        steps("\"ruff\"");
        assertSyntaxError("a.py", 2, 7, "ruff: Expected a parameter");
        fake(
                Sqruff.TOOL,
                fails("== [<string>] FAIL\nL:   1 | P:  10 | LT01 | Unexpected whitespace.\n"
                        + "L:   3 | P:   1 | ???? | Unparsable section")
        );
        steps("\"sqruff\"");
        assertSyntaxError("a.sql", 3, 1, "sqruff: Unparsable section");
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void aToolTheSystemCannotStartLeavesFilesAsTheyAre() throws IOException {
        fake(Dockerfmt.TOOL, "#!/no/such/interpreter\n");
        Engine.Result r = open().engine.run("Dockerfile", "from  a\n", Engine.Mode.FORMAT);
        assertEquals("from  a\n", r.output());
        assertTrue(r.partial());
        assertTrue(warnings.getFirst().contains("cannot run "), warnings.toString());
    }

    @Test
    @Tag("live")
    @EnabledIfEnvironmentVariable(named = "JPM_FORMAT_LIVE", matches = "1")
    void theRealToolsFormatTheirFiles() throws IOException {
        NativeTools.home = dir.resolve("tools");
        assertEquals(
                """
                        FROM eclipse-temurin:25 AS build
                        RUN apt-get update \\
                            && apt-get install -y curl
                        COPY --from=build a b
                        """,
                format("Dockerfile", """
                        from   eclipse-temurin:25 as build
                        RUN apt-get update \\
                          &&   apt-get install -y curl
                        COPY --from=build  a   b
                        """)
        );
        steps("{ \"step\": \"biome\", \"options\": { \"formatter\": { \"indentStyle\": \"space\" } } }");
        assertEquals("function f(x) {\n  return x;\n}\n", format("a.ts", "function f( x ){return x}\n"));
        assertEquals("a {\n  b: c;\n}\n", format("a.css", "a{b:c}"));
        assertTrue(run("b.ts", "let a;\nconst = {\n").syntaxError());
        steps("\"ruff\"");
        assertEquals("x = {\"a\": 1}\n", format("a.py", "x = {  'a':1 }\n"));
        assertEquals(2, run("b.py", "x = 1\ndef f(:\n").findings().getFirst().line());
        steps("\"gofumpt\"");
        assertEquals("package a\n\nfunc f() {\n\tg(1)\n}\n", format("a.go", "package a\nfunc  f( ){\n\n g( 1 )}\n"));
        assertEquals(2, run("b.go", "package a\nfunc {\n").findings().getFirst().line());
        steps("\"clangFormat\"");
        assertEquals("int main() { return 0; }\n", format("a.c", "int  main( ){return   0;}\n"));
        steps("{ \"step\": \"sqruff\", \"dialect\": \"postgres\" }");
        assertEquals("""
                SELECT
                    u.id,
                    count(*)
                FROM users u
                WHERE u.id = 1;
                """, format("a.sql", "SELECT u.id,count(*) FROM users u\nWHERE u.id=1 ;\n"));
        assertEquals(2, run("b.sql", "SELECT 1;\nSELEC a FROM b;\n").findings().getFirst().line());
        assertEquals(List.of(), warnings);
    }

    @Test
    void kotlinAndGroovyAreFormattedByDefault() throws IOException {
        assertEquals(List.of("kotlin"), defaults("src/A.kt"));
        assertEquals(List.of("kotlin"), defaults("build.gradle.kts"));
        assertEquals(List.of("groovy"), defaults("src/A.groovy"));
        assertEquals(List.of(), defaults("build.gradle"));
        config("{ \"default\": { \"lineWidth\": 90 }, \"kotlin\": { \"indentWidth\": 2 },"
                + " \"groovy\": { \"useTabs\": true } }");
        assertArrayEquals(new Integer[]{2, 90}, SpotlessSteps.ktfmtOptions(open().config.steps("A.kt").getFirst()));
        assertArrayEquals(
                new Integer[]{null, null},
                SpotlessSteps.ktfmtOptions(new SpotlessSteps.Step("kotlin", null, Map.of()))
        );
        assertEquals(
                List.of(
                        "org.eclipse.jdt.core.formatter.tabulation.char=tab",
                        "org.eclipse.jdt.core.formatter.tabulation.size=4",
                        "org.eclipse.jdt.core.formatter.indentation.size=4",
                        "org.eclipse.jdt.core.formatter.lineSplit=90"
                ),
                SpotlessSteps.greclipsePreferences(open().config.steps("A.groovy").getFirst())
        );
    }

    @Test
    void aStepWhoseJarsCannotBeHadIsSkippedAndNotTriedForEveryFile() throws Exception {
        List<String> asked = new ArrayList<>();
        SpotlessSteps.Fn fn = new SpotlessSteps.OnDemand(() -> {
            asked.add("made");
            return (text, file) -> {
                throw new IllegalStateException(new FormatException("jpm could not resolve ktfmt"));
            };
        });
        for (int i = 0; i < 2; i++) {
            NativeTools.Unavailable e =
                    assertThrows(NativeTools.Unavailable.class, () -> fn.format("a", new File("a.kt")));
            assertEquals("jpm could not resolve ktfmt", e.getMessage());
        }
        assertEquals(List.of("made"), asked);
        SpotlessSteps.Fn bad = new SpotlessSteps.OnDemand(() -> (text, file) -> {
            throw new IllegalStateException("2:7: error: Expecting ')'");
        });
        assertThrows(IllegalStateException.class, () -> bad.format("a", new File("a.kt")));
    }

    @Test
    @Tag("live")
    @EnabledIfEnvironmentVariable(named = "JPM_FORMAT_LIVE", matches = "1")
    void ktfmtFormatsKotlinInItsOwnStyle() throws IOException {
        Files.writeString(dir.resolve("project.jsonc"), "{ \"name\": \"a\", \"version\": \"1.0.0\" }");
        assertEquals("""
                class A(val x: Int) {
                    fun f(y: Int): Int {
                        return x + y
                    }
                }
                """, format("A.kt", "class A(val x:Int){\n fun f( y : Int ):Int{ return x+y }\n}\n"));
        config("{ \"kotlin\": { \"indentWidth\": 2, \"lineWidth\": 20 } }");
        assertEquals("""
                fun f(
                  a: Int,
                  b: Int,
                ) {}
                """, format("A.kt", "fun f(a: Int, b: Int) {}\n"));
        assertSyntaxErrorAt(run("A.kt", "package a\nfun f( {\n"), 2);
        assertEquals(List.of(), warnings);
    }

    private static void assertSyntaxErrorAt(Engine.Result r, int line) {
        assertTrue(r.syntaxError());
        assertEquals(line, r.findings().getFirst().line());
    }

    private static String fails(String message) {
        return "#!/bin/sh\ncat >/dev/null\ncat >&2 <<'EOF'\n" + message + "\nEOF\nexit 1\n";
    }

    private void assertSyntaxError(String file, int line, int column, String message) {
        Engine.Result r = run(file, "0123456789\n0123456789\n0123456789\n");
        assertTrue(r.syntaxError());
        Finding f = r.findings().getFirst();
        assertEquals(message, f.message());
        assertEquals(line, f.line());
        assertEquals(column, f.column());
        assertFalse(r.partial());
    }

    private void config(String json) throws IOException {
        Files.writeString(dir.resolve("jpm-format.jsonc"), json);
    }

    private void steps(String step) throws IOException {
        config("{ \"files\": [{ \"include\": [\"**/*.*\"], \"steps\": [" + step + "] }] }");
    }

    private Workspace open() {
        return Workspace.open(dir, Project.untyped(dir, "test"), false, warnings::add);
    }

    private Engine.Result run(String file, String text) {
        return open().engine.run(file, text, Engine.Mode.FORMAT);
    }

    private String format(String file, String text) {
        Engine.Result r = run(file, text);
        assertEquals(List.of(), r.findings());
        return r.output();
    }

    private void fake(NativeTools.Tool tool, String script) throws IOException {
        NativeTools.home = dir.resolve("tools");
        NativeTools.platform = "linux-x64";
        Path bin =
                Files.createDirectories(dir.resolve("tools/" + tool.name() + "/" + tool.version() + "-linux-x64"))
                        .resolve(tool.name());
        Files.writeString(bin, script);
        assertTrue(bin.toFile().setExecutable(true));
    }
}
