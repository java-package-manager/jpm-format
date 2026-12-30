package dev.jpm.format;

import dev.jpm.format.api.Severity;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The {@code prettier} and {@code eslint} steps: the tools a project installed with npm, with its versions, plugins and
 * config (ADR 0016). jpm-format installs neither: it takes the {@code node_modules} nearest to a file, up to the project's
 * root. One Node process per tool and {@code node_modules} answers a JSON object per line, as {@link SpotlessWorker} does,
 * and ends when its standard input closes.
 */
final class NodeTools implements SpotlessSteps.Linting {
    static final String PRETTIER = """
            const load = createRequire(dir + '/package.json');
            const prettier = load('prettier');
            const ignorePath = path.join(dir, '.prettierignore');
            answer = async ({ file, text }) => {
              await prettier.clearConfigCache();
              const config = await prettier.resolveConfig(file, { editorconfig: true });
              const plugins = (config && config.plugins) || [];
              const info = await prettier.getFileInfo(file, { ignorePath, plugins, resolveConfig: true });
              if (info.ignored || !info.inferredParser) return { text };
              try {
                return { text: await prettier.format(text, { ...config, filepath: file }) };
              } catch (e) {
                const at = e.loc && (e.loc.start || e.loc);
                if (!at) throw e;
                return { line: at.line, column: at.column, error: e.message.split('\\n')[0].replace(/ \\(\\d+:\\d+\\)$/, '') };
              }
            };
            """;
    static final String ESLINT = """
            const load = createRequire(dir + '/package.json');
            const eslint = load('eslint');
            const lint = async (ESLint, fix, { file, text }) => {
              const tool = new ESLint({ cwd: dir, fix });
              return (await tool.lintText(text, { filePath: file, warnIgnored: false }))[0];
            };
            const message = m =>
              ({ line: m.line || 1, column: m.column || 1, error: m.severity === 2, rule: m.ruleId, message: m.message });
            answer = async request => {
              const ESLint = eslint.loadESLint ? await eslint.loadESLint({ cwd: dir }) : eslint.ESLint;
              const fixed = await lint(ESLint, true, request);
              if (!fixed) return { text: request.text };
              const fatal = fixed.messages.find(m => m.fatal);
              if (fatal) return { line: fatal.line || 1, column: fatal.column || 1, error: fatal.message };
              const text = fixed.output === undefined ? request.text : fixed.output;
              if (!request.check || text === request.text) return { text, messages: fixed.messages.map(message) };
              const before = await lint(ESLint, false, request);
              return { text, messages: before.messages.filter(m => !m.fix).map(message) };
            };
            """;
    private static final String SERVE = """
            const { createRequire } = require('node:module');
            const path = require('node:path');
            const dir = process.argv[1];
            const write = process.stdout.write.bind(process.stdout);
            process.stdout.write = process.stderr.write.bind(process.stderr);
            let answer;
            let broken;
            try {
              %s
            } catch (e) {
              broken = e;
            }
            (async () => {
              for await (const line of require('node:readline').createInterface({ input: process.stdin })) {
                let out;
                try {
                  if (broken) throw broken;
                  out = await answer(JSON.parse(line));
                } catch (e) {
                  out = { failed: String((e && e.message) || e) };
                }
                write(JSON.stringify(out) + '\\n');
              }
              process.exit(0);
            })();
            """;

    /**
     * The program that runs the scripts; tests replace it.
     */
    static volatile String node = "node";

    private final Path root;
    private final String name;
    private final String script;
    private final Map<Path, Server> servers = new ConcurrentHashMap<>();

    private NodeTools(Path root, String name, String script) {
        this.root = root.toAbsolutePath().normalize();
        this.name = name;
        this.script = script;
    }

    static NodeTools prettier(Path root) {
        return new NodeTools(root, "prettier", PRETTIER);
    }

    static NodeTools eslint(Path root) {
        return new NodeTools(root, "eslint", ESLINT);
    }

    @Override
    public String format(String text, File file) throws IOException {
        return lint(text, file, false).text();
    }

    @Override
    public SpotlessSteps.Linted lint(String text, File file, boolean check) throws IOException {
        Path at = file.toPath().toAbsolutePath().normalize();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("file", at.toString());
        request.put("text", text);
        request.put("check", check);
        Map<String, Object> answer = servers.computeIfAbsent(installed(at), Server::new).ask(request);
        if (answer.get("failed") instanceof String failed) throw new IllegalStateException(failed);
        if (answer.get("error") instanceof String error)
            throw new SpotlessSteps.SyntaxError(error, number(answer, "line"), number(answer, "column"));
        List<SpotlessSteps.Message> messages = new ArrayList<>();
        if (answer.get("messages") instanceof List<?> found) {
            for (Object o : found) {
                if (!(o instanceof Map<?, ?> m)) continue;
                String rule = m.get("rule") instanceof String r ? " (" + r + ")" : "";
                messages.add(new SpotlessSteps.Message(
                        number(m, "line"),
                        number(m, "column"),
                        Boolean.TRUE.equals(m.get("error")) ? Severity.ERROR : Severity.WARN,
                        m.get("message") + rule
                ));
            }
        }
        return new SpotlessSteps.Linted(((String) answer.get("text")).replace("\r\n", "\n"), messages);
    }

    private static int number(Map<?, ?> m, String key) {
        return m.get(key) instanceof Number n ? n.intValue() : 1;
    }

    /**
     * The nearest folder above a file whose {@code node_modules} has the tool.
     */
    private Path installed(Path file) {
        for (Path dir = file.getParent(); dir != null && dir.startsWith(root); dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("node_modules").resolve(name).resolve("package.json"))) return dir;
        }
        throw new NativeTools.Unavailable("no node_modules in the project has " + name
                + " for these files; install it with npm, as the project does");
    }

    private final class Server {
        private final Path dir;
        private Process process;
        private BufferedWriter requests;
        private BufferedReader answers;

        Server(Path dir) {
            this.dir = dir;
        }

        synchronized Map<String, Object> ask(Map<String, Object> request) throws IOException {
            if (process == null || !process.isAlive()) start();
            requests.write(Json.write(request));
            requests.newLine();
            requests.flush();
            String line = answers.readLine();
            if (line == null) throw new IOException("the Node process that runs " + name + " stopped");
            return Json.object(line, name + "'s answer");
        }

        private void start() {
            try {
                process = new ProcessBuilder(node, "-e", SERVE.formatted(script), "--", dir.toString())
                        .directory(dir.toFile())
                        .redirectError(ProcessBuilder.Redirect.INHERIT)
                        .start();
            } catch (IOException e) {
                throw new NativeTools.Unavailable("it needs Node, and " + node + " cannot run: " + e.getMessage());
            }
            requests = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            answers = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
