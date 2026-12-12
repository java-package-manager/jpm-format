package dev.jpm.format;

import dev.jpm.api.model.Problem;
import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * {@code jpm format lsp} ({@code jpm-format lsp}): a language server over stdio for VS Code, Zed, Neovim and
 * other editors. For every file {@code jpm format} formats (Java, and the files that have steps) it publishes
 * findings as diagnostics while you type, formats documents, and offers each finding's fix as a quick fix; it
 * formats selections of Java files. In {@code project.jsonc} it shows jpm's own warnings and errors, from
 * {@code jpm check} over jpm's protocol, when the file is opened and saved.
 */
final class Lsp {
    private final InputStream in;
    private final OutputStream out;
    private final Map<String, String> docs = new ConcurrentHashMap<>();
    private final Map<String, List<Finding>> findings = new ConcurrentHashMap<>();
    private final Map<String, List<Object>> problems = new ConcurrentHashMap<>();
    private final Map<String, Engine.Result> formatted = new ConcurrentHashMap<>();
    private final BlockingQueue<Map<String, Object>> inbox = new LinkedBlockingQueue<>();
    private final Set<Object> cancelled = ConcurrentHashMap.newKeySet();
    private final Set<String> stale = new LinkedHashSet<>();
    private Workspace ws;
    private Path root;
    private boolean shutdown;
    private boolean resolvesEdits;

    /**
     * How long typing pauses before the changed files are checked.
     */
    static final long SETTLE_MS = 150;

    private static final int REQUEST_CANCELLED = -32800;
    private static final String FIX_ALL = "source.fixAll";
    private static final Map<String, Object> END = Map.of();
    private final Function<Path, List<Problem>> checker;
    private final Executor checks;

    /**
     * The checks of {@code jpm check} that are about project.jsonc itself and need no build.
     */
    static final List<String> MANIFEST_CHECKS = List.of("manifest", "dependencies", "license", "paths");

    Lsp(InputStream in, OutputStream out) {
        this(in, out, dir -> Project.check(dir, MANIFEST_CHECKS), Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "jpm-format-check");
            t.setDaemon(true);
            return t;
        }));
    }

    Lsp(InputStream in, OutputStream out, Function<Path, List<Problem>> checker, Executor checks) {
        this.in = in;
        this.out = out;
        this.checker = checker;
        this.checks = checks;
    }

    /**
     * Handles the messages in order. A thread of its own reads them, so the loop sees what is still waiting: a
     * request whose {@code $/cancelRequest} is already in is answered as cancelled without doing its work, and the
     * files changed while you type are checked once you pause for {@value #SETTLE_MS} ms, or before a request about
     * one of them, rather than once for every keystroke.
     */
    int run() {
        Thread reader = new Thread(this::readAll, "jpm-format-lsp-read");
        reader.setDaemon(true);
        reader.start();
        return loop();
    }

    /**
     * Like {@link #run()}, but reads the input to its end before handling it, so what is waiting at each message
     * does not depend on timing; for tests.
     */
    int runBuffered() {
        readAll();
        return loop();
    }

    private int loop() {
        try {
            while (true) {
                Map<String, Object> msg = next();
                if (msg == END) return shutdown ? 0 : 1;
                Object id = msg.get("id");
                String method = (String) msg.get("method");
                if (method == null) continue;
                if (method.equals("$/cancelRequest")) {
                    cancelled.remove(params(msg).get("id"));
                    continue;
                }
                if (id != null && cancelled.remove(id)) {
                    respond(id, null, error(REQUEST_CANCELLED, "cancelled"));
                    continue;
                }
                try {
                    Object result = handle(method, params(msg));
                    if (method.equals("exit")) return shutdown ? 0 : 1;
                    if (id != null) respond(id, result, null);
                } catch (FormatException | IllegalArgumentException e) {
                    if (id != null) respond(id, null, error(-32603, e.getMessage()));
                    else log(e.getMessage());
                } catch (UnsupportedOperationException e) {
                    if (id != null) respond(id, null, error(-32601, "Unknown method " + method));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 1;
        }
    }

    /**
     * The next message; while none is waiting and files changed since they were last checked, waits
     * {@value #SETTLE_MS} ms for one and checks those files if none comes.
     */
    private Map<String, Object> next() throws InterruptedException {
        Map<String, Object> msg = inbox.poll();
        if (msg != null) return msg;
        if (!stale.isEmpty()) {
            msg = inbox.poll(SETTLE_MS, TimeUnit.MILLISECONDS);
            if (msg != null) return msg;
            for (String uri : List.copyOf(stale)) lintIfStale(uri);
        }
        return inbox.take();
    }

    private void readAll() {
        try {
            Map<String, Object> msg;
            while ((msg = read()) != null) {
                if ("$/cancelRequest".equals(msg.get("method"))) {
                    Object id = params(msg).get("id");
                    if (id != null) cancelled.add(id);
                }
                inbox.add(msg);
            }
        } catch (IOException | RuntimeException e) {
            log("reading: " + e.getMessage());
        } finally {
            inbox.add(END);
        }
    }

    private void lintIfStale(String uri) {
        if (stale.remove(uri)) lint(uri);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Map<String, Object> msg) {
        Object p = msg.get("params");
        return p instanceof Map ? (Map<String, Object>) p : Map.of();
    }

    @SuppressWarnings("unchecked")
    private Object handle(String method, Map<String, Object> p) {
        switch (method) {
            case "initialize" -> {
                Object uri = p.get("rootUri");
                root = uri instanceof String s
                        ? Path.of(URI.create(s))
                        : Path.of("").toAbsolutePath();
                root = Project.findRoot(root);
                reload();
                resolvesEdits = resolvesEdits(p);
                Map<String, Object> caps = new LinkedHashMap<>();
                caps.put(
                        "textDocumentSync",
                        Map.of("openClose", true, "change", 1, "save", Map.of("includeText", false)));
                caps.put("documentFormattingProvider", true);
                caps.put("documentRangeFormattingProvider", true);
                caps.put(
                        "codeActionProvider",
                        Map.of("codeActionKinds", List.of("quickfix", FIX_ALL), "resolveProvider", resolvesEdits));
                return Map.of(
                        "capabilities", caps, "serverInfo", Map.of("name", "jpm-format", "version", Main.VERSION));
            }
            case "initialized", "$/cancelRequest", "$/setTrace", "workspace/didChangeConfiguration", "exit" -> {
                return null;
            }
            case "shutdown" -> {
                for (String uri : List.copyOf(stale)) lintIfStale(uri);
                shutdown = true;
                return null;
            }
            case "textDocument/didOpen" -> {
                Map<String, Object> td = (Map<String, Object>) p.get("textDocument");
                docs.put((String) td.get("uri"), (String) td.get("text"));
                lint((String) td.get("uri"));
                if (isManifest((String) td.get("uri"))) checkManifest((String) td.get("uri"));
                return null;
            }
            case "textDocument/didChange" -> {
                String uri = uri(p);
                List<Object> changes = (List<Object>) p.get("contentChanges");
                Map<String, Object> last = (Map<String, Object>) changes.getLast();
                docs.put(uri, (String) last.get("text"));
                stale.add(uri);
                return null;
            }
            case "textDocument/didSave" -> {
                String uri = uri(p);
                String name = Path.of(URI.create(uri)).getFileName().toString();
                if (name.equals("project.jsonc") || name.equals(Config.FILE) || uri.contains("/rules/")) {
                    reload();
                    stale.clear();
                    for (String u : docs.keySet()) lint(u);
                }
                if (isManifest(uri)) checkManifest(uri);
                return null;
            }
            case "textDocument/didClose" -> {
                String uri = uri(p);
                docs.remove(uri);
                stale.remove(uri);
                formatted.remove(uri);
                findings.remove(uri);
                problems.remove(uri);
                publish(uri, List.of(), "");
                return null;
            }
            case "textDocument/formatting" -> {
                String uri = uri(p);
                String text = docs.get(uri);
                if (text == null || !formats(uri)) return List.of();
                Engine.Result r = format(uri, text);
                return r.changed() ? List.of(edit(text, 0, text.length(), r.output())) : List.of();
            }
            case "textDocument/rangeFormatting" -> {
                String uri = uri(p);
                String text = docs.get(uri);
                if (text == null || !isJava(uri)) return List.of();
                Map<String, Object> range = (Map<String, Object>) p.get("range");
                Source src = new Source(rel(uri), text);
                int s = offset(src, (Map<String, Object>) range.get("start")),
                        e = offset(src, (Map<String, Object>) range.get("end"));
                String outText = ws.engine.formatRange(rel(uri), text, s, e);
                return outText.equals(text) ? List.of() : List.of(edit(text, 0, text.length(), outText));
            }
            case "textDocument/codeAction" -> {
                String uri = uri(p);
                lintIfStale(uri);
                return codeActions(uri, (Map<String, Object>) p.get("range"), (Map<String, Object>) p.get("context"));
            }
            case "codeAction/resolve" -> {
                return resolve(p);
            }
            default -> {
                if (method.startsWith("$/")) return null;
                throw new UnsupportedOperationException(method);
            }
        }
    }

    private void reload() {
        ws = Workspace.open(root, false, this::log);
        formatted.clear();
    }

    /**
     * Whether the client fills in a code action's {@code edit} by asking {@code codeAction/resolve}, as its
     * {@code initialize} params say: then the whole file is formatted only when "Format and apply safe fixes" is
     * picked, not each time the editor asks which actions there are.
     */
    @SuppressWarnings("unchecked")
    private static boolean resolvesEdits(Map<String, Object> p) {
        Object caps = p.get("capabilities");
        for (String key : List.of("textDocument", "codeAction", "resolveSupport")) {
            if (!(caps instanceof Map)) return false;
            caps = ((Map<String, Object>) caps).get(key);
        }
        return caps instanceof Map<?, ?> m && m.get("properties") instanceof List<?> l && l.contains("edit");
    }

    /**
     * {@code text} formatted, from the last time it was if the file has not changed since.
     */
    private Engine.Result format(String uri, String text) {
        Engine.Result r = formatted.get(uri);
        if (r != null && r.original().equals(text)) return r;
        r = ws.engine.run(rel(uri), text, Engine.Mode.FORMAT);
        formatted.put(uri, r);
        return r;
    }

    @SuppressWarnings("unchecked")
    private static String uri(Map<String, Object> p) {
        return (String) ((Map<String, Object>) p.get("textDocument")).get("uri");
    }

    private static boolean isJava(String uri) {
        return uri.endsWith(".java");
    }

    /**
     * True if jpm-format formats the file at {@code uri}, as {@code jpm format} would pick it: a Java file, or one
     * that has steps by its extension or the config's {@code "files"}.
     */
    private boolean formats(String uri) {
        return isJava(uri) || !ws.config.steps(rel(uri)).isEmpty();
    }

    private static boolean isManifest(String uri) {
        return uri.startsWith("file:") && uri.endsWith("/project.jsonc");
    }

    /**
     * Publishes jpm's problems with the project.jsonc at {@code uri}, each at the value it is about. jpm reads the file
     * from disk, so this runs when it is opened and saved, on a thread of its own: starting jpm takes a moment.
     */
    private void checkManifest(String uri) {
        Path file = Path.of(URI.create(uri));
        checks.execute(() -> {
            List<Problem> problems;
            try {
                problems = checker.apply(file.getParent());
            } catch (RuntimeException e) {
                log("jpm check: " + e.getMessage());
                return;
            }
            String text = docs.get(uri);
            if (text == null) {
                try {
                    text = Files.readString(file);
                } catch (IOException e) {
                    return;
                }
            }
            publishProblems(uri, file, problems, text);
        });
    }

    private void publishProblems(String uri, Path file, List<Problem> found, String text) {
        Source src = new Source(uri, text);
        Path self = file.toAbsolutePath().normalize();
        List<Object> diags = new ArrayList<>();
        for (Problem p : found) {
            if (p.file() != null && !p.file().toAbsolutePath().normalize().equals(self)) continue;
            int line = Math.max(1, Math.min(p.line() == null ? 1 : p.line(), src.lineCount()));
            int start = src.lineStart(line);
            int end = src.lineStart(line + 1);
            while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
            int from = start;
            if (p.column() != null && p.column() > 1) from = Math.min(end, start + p.column() - 1);
            else while (from < end && Character.isWhitespace(text.charAt(from))) from++;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("range", range(src, from, end));
            d.put("severity", "warning".equals(p.severity()) ? 2 : 1);
            d.put("source", "jpm");
            if (p.check() != null) d.put("code", p.check());
            d.put("message", p.message() + (p.hint() == null ? "" : " (" + p.hint() + ")"));
            diags.add(d);
        }
        problems.put(uri, diags);
        publish(uri, findings.getOrDefault(uri, List.of()), text);
    }

    private String rel(String uri) {
        Path p = uri.startsWith("file:") ? Path.of(URI.create(uri)) : Path.of(uri);
        return Config.rel(root, p);
    }

    private void lint(String uri) {
        String text = docs.get(uri);
        if (text == null || !formats(uri)) return;
        String rel = rel(uri);
        if (ws.config.ignored(rel)) {
            publish(uri, List.of(), text);
            return;
        }
        Engine.Result r = ws.engine.run(rel, text, Engine.Mode.CHECK);
        findings.put(uri, r.findings());
        publish(uri, r.findings(), text);
    }

    /**
     * Publishes {@code fs} together with jpm's problems with the file, if it is a project.jsonc: each publication
     * replaces the file's diagnostics, so both go in every one.
     */
    private void publish(String uri, List<Finding> fs, String text) {
        Source src = new Source(uri, text);
        List<Object> diags = new ArrayList<>(problems.getOrDefault(uri, List.of()));
        for (Finding f : fs) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("range", range(src, f.start(), f.end()));
            d.put("severity", f.severity() == Severity.ERROR ? 1 : 2);
            d.put("source", "jpm-format");
            d.put("code", f.category() + "/" + f.rule());
            Lint rule = ws.registry.rules.get(f.rule());
            if (rule != null && rule.docs() != null) d.put("codeDescription", Map.of("href", rule.docs()));
            d.put("message", f.message());
            diags.add(d);
        }
        notify("textDocument/publishDiagnostics", Map.of("uri", uri, "diagnostics", diags));
    }

    /**
     * The fixes of the findings in {@code range}, and "Format and apply safe fixes" for the whole file, of the kinds
     * {@code context}'s {@code only} asks for. The file is formatted to find out whether that changes it only when
     * the client cannot resolve the edit later and the file has findings: with none, {@code jpm format} leaves it as
     * it is.
     */
    @SuppressWarnings("unchecked")
    private List<Object> codeActions(String uri, Map<String, Object> range, Map<String, Object> context) {
        String text = docs.get(uri);
        List<Object> out = new ArrayList<>();
        if (text == null || !formats(uri)) return out;
        List<Finding> fs = findings.getOrDefault(uri, List.of());
        List<String> only = context != null && context.get("only") instanceof List<?> l ? (List<String>) l : null;
        if (wanted(only, "quickfix")) {
            Source src = new Source(uri, text);
            int s = offset(src, cast(range.get("start"))), e = offset(src, cast(range.get("end")));
            for (Finding f : fs) {
                if (f.fix() == null || f.end() < s || f.start() > e) continue;
                List<Object> edits = new ArrayList<>();
                for (Fix.Edit ed : f.fix().edits()) edits.add(edit(text, ed.start(), ed.end(), ed.replacement()));
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("title", f.fix().description() + " (" + f.rule() + ")");
                a.put("kind", "quickfix");
                a.put("edit", Map.of("changes", Map.of(uri, edits)));
                out.add(a);
            }
        }
        if (!wanted(only, FIX_ALL) || fs.isEmpty()) return out;
        Engine.Result known = formatted.get(uri);
        if (known != null && known.original().equals(text) && !known.changed()) return out;
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("title", "Format and apply safe fixes (jpm format)");
        a.put("kind", FIX_ALL);
        if (resolvesEdits) {
            a.put("data", Map.of("uri", uri));
            out.add(a);
            return out;
        }
        Engine.Result r = format(uri, text);
        if (!r.changed()) return out;
        a.put("edit", fixAll(uri, text, r));
        out.add(a);
        return out;
    }

    /**
     * Fills in the {@code edit} of "Format and apply safe fixes", formatting the file as it is now.
     */
    private Map<String, Object> resolve(Map<String, Object> action) {
        Map<String, Object> out = new LinkedHashMap<>(action);
        if (!(action.get("data") instanceof Map<?, ?> data) || !(data.get("uri") instanceof String uri)) return out;
        String text = docs.get(uri);
        if (text == null || !formats(uri)) return out;
        out.put("edit", fixAll(uri, text, format(uri, text)));
        return out;
    }

    private static Map<String, Object> fixAll(String uri, String text, Engine.Result r) {
        List<Object> edits = r.changed() ? List.of(edit(text, 0, text.length(), r.output())) : List.of();
        return Map.of("changes", Map.of(uri, edits));
    }

    /**
     * Whether a code action of {@code kind} is among those {@code only} asks for: all are when it is absent, and
     * {@code source} takes in {@code source.fixAll}.
     */
    private static boolean wanted(List<String> only, String kind) {
        return only == null || only.stream().anyMatch(k -> kind.equals(k) || kind.startsWith(k + "."));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> edit(String text, int s, int e, String replacement) {
        return Map.of("range", range(new Source("", text), s, e), "newText", replacement);
    }

    private static Map<String, Object> range(Source src, int s, int e) {
        return Map.of("start", pos(src, s), "end", pos(src, e));
    }

    /**
     * LSP positions count UTF-16 units, as Java strings do.
     */
    private static Map<String, Object> pos(Source src, int offset) {
        int line = src.line(offset);
        return Map.of("line", line - 1, "character", offset - src.lineStart(line));
    }

    private static int offset(Source src, Map<String, Object> pos) {
        int line = ((Number) pos.get("line")).intValue() + 1;
        int ch = ((Number) pos.get("character")).intValue();
        return Math.min(src.text.length(), src.lineStart(line) + ch);
    }

    private void log(String msg) {
        notify("window/logMessage", Map.of("type", 2, "message", msg));
    }

    private static Map<String, Object> error(int code, String msg) {
        return Map.of("code", code, "message", msg == null ? "error" : msg);
    }

    private Map<String, Object> read() throws IOException {
        int length = -1;
        while (true) {
            String line = readLine();
            if (line == null) return null;
            if (line.isEmpty()) break;
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Content-Length")) {
                length = Integer.parseInt(line.substring(c + 1).trim());
            }
        }
        if (length < 0) throw new IOException("message without Content-Length");
        byte[] body = in.readNBytes(length);
        if (body.length < length) return null;
        return Json.object(new String(body, StandardCharsets.UTF_8), "LSP message");
    }

    private String readLine() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
        }
        if (c == -1 && b.size() == 0) return null;
        return b.toString(StandardCharsets.US_ASCII);
    }

    private void respond(Object id, Object result, Map<String, Object> error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        if (error != null) m.put("error", error);
        else m.put("result", result);
        send(m);
    }

    private void notify(String method, Object params) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("method", method);
        m.put("params", params);
        send(m);
    }

    private synchronized void send(Map<String, Object> m) {
        byte[] body = Json.write(m).getBytes(StandardCharsets.UTF_8);
        try {
            out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (IOException ignored) {
        }
    }
}
