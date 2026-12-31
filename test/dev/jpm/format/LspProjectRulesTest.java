package dev.jpm.format;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The project-wide rules in the language server, which answers while the test waits.
 */
@Timeout(60)
class LspProjectRulesTest {
    @TempDir
    Path dir;

    private final PipedOutputStream toServer = new PipedOutputStream();
    private PipedInputStream fromServer;
    private Thread server;
    private String shape;
    private String user;

    @BeforeEach
    void start() throws IOException {
        Files.createDirectories(dir.resolve("src/a"));
        Files.writeString(
                dir.resolve("jpm-format.jsonc"),
                "{ \"linter\": { \"rules\": { \"correctness\": { \"UnusedDeclaration\": \"warn\" } } } }"
        );
        Files.writeString(
                dir.resolve("src/a/Shape.java"),
                "package a;\n\nclass Shape {\n    int sides() {\n        return 3;\n    }\n}\n"
        );
        Files.writeString(
                dir.resolve("src/a/User.java"),
                "package a;\n\nclass User {\n    static final int N = new Shape().sides();\n\n    int used() {\n       "
                        + " return N;\n    }\n}\n"
        );
        shape = dir.resolve("src/a/Shape.java").toUri().toString();
        user = dir.resolve("src/a/User.java").toUri().toString();
        PipedOutputStream out = new PipedOutputStream();
        fromServer = new PipedInputStream(out, 1 << 20);
        Project typed = new Project(
                dir, List.of(new Project.Module(dir, List.of(dir.resolve("src")), List.of())), null
        );
        Lsp lsp = new Lsp(new PipedInputStream(toServer, 1 << 20), out, d -> List.of(), Runnable::run) {
            @Override
            Project load(Path root) {
                return typed;
            }
        };
        server = new Thread(lsp::run);
        server.start();
        send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                + Json.quote(dir.toUri().toString()) + "}}");
    }

    @AfterEach
    void stop() throws IOException, InterruptedException {
        send("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"shutdown\"}");
        send("{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}");
        server.join();
    }

    private void send(String m) throws IOException {
        byte[] body = m.getBytes(StandardCharsets.UTF_8);
        toServer.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        toServer.write(body);
        toServer.flush();
    }

    private void text(String method, String uri, String text) throws IOException {
        send("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/" + method
                + "\",\"params\":{\"textDocument\":{\"uri\":" + Json.quote(uri) + ",\"text\":" + Json.quote(text)
                + "},\"contentChanges\":[{\"text\":" + Json.quote(text) + "}]}}");
    }

    /**
     * Reads what the server sends until it publishes the unused declarations {@code expected} for {@code uri}, each as its
     * line and message.
     */
    private void await(String uri, String... expected) throws IOException {
        while (true) {
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) head.append((char) fromServer.read());
            int length = Integer.parseInt(head.substring(head.indexOf(":") + 1).strip());
            Map<String, Object> m = Json.object(
                    new String(fromServer.readNBytes(length), StandardCharsets.UTF_8), "test"
            );
            if (!"textDocument/publishDiagnostics".equals(m.get("method"))) continue;
            Map<?, ?> params = (Map<?, ?>) m.get("params");
            if (!uri.equals(params.get("uri"))) continue;
            TreeSet<String> found = new TreeSet<>();
            for (Object o : (List<?>) params.get("diagnostics")) {
                Map<?, ?> d = (Map<?, ?>) o;
                if (!"correctness/UnusedDeclaration".equals(d.get("code"))) continue;
                found.add(((Map<?, ?>) ((Map<?, ?>) d.get("range")).get("start")).get("line") + " " + d.get("message"));
            }
            if (found.equals(new TreeSet<>(List.of(expected)))) return;
        }
    }

    @Test
    void theyFollowWhatIsTypedInEveryOpenFile() throws IOException {
        String used = Files.readString(dir.resolve("src/a/User.java"));
        text("didOpen", user, used);
        await(user, "5 Method 'used()' is never used");
        text("didOpen", shape, Files.readString(dir.resolve("src/a/Shape.java")));
        await(shape);
        text("didChange", user, "\n" + used.replace("new Shape().sides()", "4"));
        await(user, "6 Method 'used()' is never used");
        await(shape, "3 Method 'sides()' is never used");
        text("didChange", user, used.replace("new Shape().sides()", "4 +"));
        await(shape);
        text("didClose", user, "");
        await(user);
        text(
                "didChange",
                shape,
                "package a;\n\nclass Shape {\n    int sides() {\n        return 3;\n    }\n\n    int more() {\n        "
                        + "return 4;\n    }\n}\n"
        );
        await(shape, "7 Method 'more()' is never used");
    }

    @Test
    void theirFixesAreOffered() throws IOException {
        text("didOpen", user, Files.readString(dir.resolve("src/a/User.java")));
        await(user, "5 Method 'used()' is never used");
        send(
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/codeAction\",\"params\":{\"textDocument\":{\"uri\":"
                        + Json.quote(user)
                        + "},\"range\":{\"start\":{\"line\":5,\"character\":0},\"end\":{\"line\":5,\"character\":20}}}}"
        );
        StringBuilder seen = new StringBuilder();
        while (!seen.toString().contains("\"id\":2,")) seen.append((char) fromServer.read());
        while (!seen.toString().endsWith("(UnusedDeclaration)\"")) seen.append((char) fromServer.read());
        assertEquals("Delete used (UnusedDeclaration)\"", seen.substring(seen.lastIndexOf("Delete")));
    }
}
