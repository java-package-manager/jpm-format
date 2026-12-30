package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Severity;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The steps that run what the project installed with npm: with a fake Node that answers what a test tells it, and (tagged
 * {@code live}, only with {@code JPM_FORMAT_LIVE=1}) with Node, Prettier and ESLint from npm.
 */
class NodeToolsTest {
    @TempDir
    Path dir;

    private final String node0 = NodeTools.node;
    private final List<String> warnings = new ArrayList<>();

    @AfterEach
    void restore() {
        NodeTools.node = node0;
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void whatEslintCannotFixIsReportedWhereItIs() throws IOException {
        steps("\"eslint\"");
        installed("front", "eslint");
        answers("""
                {"text":"const a = 1;\\nb();\\n","messages":[\
                {"line":2,"column":1,"error":true,"rule":"no-undef","message":"no b"},\
                {"line":1,"column":7,"error":false,"rule":null,"message":"unused"}]}""");
        Engine.Result r = run("front/src/a.js", "let a = 1;\r\nb();\r\n", Engine.Mode.FORMAT);
        assertEquals("const a = 1;\r\nb();\r\n", r.output());
        assertTrue(r.partial(), "ESLint's config may change, so nothing is cached");
        assertEquals(
                List.of("1:7 WARN eslint: unused", "2:1 ERROR eslint: no b (no-undef)"),
                r.findings().stream().map(NodeToolsTest::show).toList()
        );
        assertEquals(14, r.findings().getLast().start());
        r = run("front/src/a.js", "let a = 1;\nb();\n", Engine.Mode.CHECK);
        assertEquals("Not formatted by eslint", r.findings().getFirst().message());
        assertEquals(3, r.findings().size());
        assertEquals(List.of(), warnings);
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void failuresOfAFileStayWithIt() throws IOException {
        steps("\"prettier\"");
        installed(".", "prettier");
        answers("{\"line\":2,\"column\":3,\"error\":\"Unexpected token\"}");
        Engine.Result r = run("a.ts", "a\nbcd\n", Engine.Mode.FORMAT);
        assertTrue(r.syntaxError());
        assertEquals("2:3 ERROR prettier: Unexpected token", show(r.findings().getFirst()));
        answers("{\"failed\":\"Cannot find package 'x'\"}");
        r = run("a.ts", "a\n", Engine.Mode.FORMAT);
        assertEquals("a\n", r.output());
        assertEquals("the prettier step failed: Cannot find package 'x'", r.findings().getFirst().message());
    }

    @Test
    void withoutTheToolOrNodeFilesStayAsTheyAre() throws IOException {
        steps("\"prettier\"");
        Engine.Result r = run("a.ts", "a\n", Engine.Mode.FORMAT);
        assertEquals("a\n", r.output());
        assertTrue(r.partial());
        assertEquals(List.of(), r.findings());
        assertTrue(warnings.getFirst().contains("no node_modules in the project has prettier"), warnings.toString());
        installed(".", "prettier");
        NodeTools.node = dir.resolve("no-node").toString();
        assertEquals("a\n", run("a.ts", "a\n", Engine.Mode.FORMAT).output());
        assertTrue(warnings.getLast().contains("it needs Node"), warnings.toString());
    }

    @Test
    void placesMoveWithTheLinesAroundThem() {
        assertEquals(6, SpotlessSteps.moved("a\nb\nc\n", "a\nx\ny\nc\n", 4));
        assertEquals(2, SpotlessSteps.moved("a\nx\nc\n", "a\nc\n", 4));
        assertEquals(4, SpotlessSteps.moved("a\nx1\ny1\nc\n", "a\nx\ny\nc\n", 6), "the second of two changed lines");
        assertEquals(0, SpotlessSteps.moved("a\n", "", 0));
    }

    @Test
    @Tag("live")
    @EnabledIfEnvironmentVariable(named = "JPM_FORMAT_LIVE", matches = "1")
    void theRealToolsRunWithThePluginsOfTheProject() throws IOException, InterruptedException {
        steps("\"prettier\", \"eslint\"");
        Path front = Files.createDirectories(dir.resolve("front"));
        Files.writeString(front.resolve("package.json"), "{ \"private\": true }");
        Process npm = new ProcessBuilder(
                "npm",
                "install",
                "--no-audit",
                "--no-fund",
                "prettier@3",
                "eslint@9",
                "typescript@5",
                "prettier-plugin-organize-imports@4"
        )
                .directory(front.toFile())
                .inheritIO()
                .start();
        assertEquals(0, npm.waitFor());
        Files.writeString(
                front.resolve(".prettierrc"),
                "{ \"semi\": false, \"plugins\": [\"prettier-plugin-organize-imports\"] }"
        );
        Files.writeString(front.resolve(".prettierignore"), "ignored.js\n");
        Files.writeString(
                front.resolve("eslint.config.mjs"),
                "console.log('noise'); export default [{ rules: { 'prefer-const': 2, 'no-undef': 2 } }]"
        );
        String text = "import {b,a} from \"x\";\nlet  q=a( b );\nq2( q );\n";
        Engine.Result r = run("front/a.js", text, Engine.Mode.FORMAT);
        assertEquals("import { a, b } from \"x\"\nconst q = a(b)\nq2(q)\n", r.output());
        assertEquals(
                List.of("3:1 ERROR eslint: 'q2' is not defined. (no-undef)"),
                r.findings().stream().map(NodeToolsTest::show).toList()
        );
        r = run("front/a.js", text, Engine.Mode.CHECK);
        assertEquals("3:1 ERROR eslint: 'q2' is not defined. (no-undef)", show(r.findings().getLast()));
        r = run("front/b.js", "let a;\nconst = {\n", Engine.Mode.FORMAT);
        assertTrue(r.syntaxError());
        assertEquals(2, r.findings().getFirst().line());
        steps("\"prettier\"");
        assertEquals("a ( )\n", run("front/ignored.js", "a ( )\n", Engine.Mode.FORMAT).output());
        r = run("front/a.unknown", "a ( )\n", Engine.Mode.FORMAT);
        assertEquals("a ( )\n", r.output());
        assertFalse(r.syntaxError());
        assertEquals(List.of(), r.findings());
        assertEquals(List.of(), warnings);
    }

    private static String show(Finding f) {
        String level = f.severity() == Severity.ERROR ? "ERROR" : "WARN";
        return f.line() + ":" + f.column() + " " + level + " " + f.message();
    }

    private void installed(String folder, String tool) throws IOException {
        Path at = Files.createDirectories(dir.resolve(folder).resolve("node_modules").resolve(tool));
        Files.writeString(at.resolve("package.json"), "{}");
    }

    private void answers(String json) throws IOException {
        Path fake = dir.resolve("node-" + System.nanoTime());
        Files.writeString(fake, "#!/bin/sh\nwhile read -r line; do cat <<'EOF'\n" + json + "\nEOF\ndone\n");
        assertTrue(fake.toFile().setExecutable(true));
        NodeTools.node = fake.toString();
        SpotlessSteps.reset();
    }

    private void steps(String steps) throws IOException {
        Files.writeString(
                dir.resolve("jpm-format.jsonc"),
                "{ \"files\": [{ \"include\": [\"**/*.*\"], \"steps\": [" + steps + "] }] }"
        );
    }

    private Engine.Result run(String file, String text, Engine.Mode mode) {
        return Workspace.open(dir, Project.untyped(dir, "test"), false, warnings::add).engine.run(file, text, mode);
    }
}
