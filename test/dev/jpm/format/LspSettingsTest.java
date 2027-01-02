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

/**
 * The language server follows changes of the settings, which it shows by checking the open files again.
 */
@Timeout(60)
class LspSettingsTest {
    private static final String FOUR = "class A {\n    int x;\n}\n";
    private static final String TWO = "{ \"java\": { \"indentWidth\": 2 } }\n";
    @TempDir
    Path dir;

    private final PipedOutputStream toServer = new PipedOutputStream();
    private PipedInputStream fromServer;
    private Thread server;
    private String java;
    private String settings;

    @BeforeEach
    void start() throws IOException {
        Files.createDirectories(dir.resolve("src"));
        Files.writeString(dir.resolve("src/A.java"), FOUR);
        Files.writeString(dir.resolve("jpm-format.jsonc"), "{}\n");
        java = dir.resolve("src/A.java").toUri().toString();
        settings = dir.resolve("jpm-format.jsonc").toUri().toString();
        PipedOutputStream out = new PipedOutputStream();
        fromServer = new PipedInputStream(out, 1 << 20);
        Lsp lsp = new Lsp(new PipedInputStream(toServer, 1 << 20), out, d -> List.of(), Runnable::run) {
            @Override
            Project load(Path root) {
                return Project.untyped(root, "test");
            }
        };
        server = new Thread(lsp::run);
        server.start();
        send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":"
                + Json.quote(dir.toUri().toString()) + "}}");
        text("didOpen", java, FOUR);
        awaitFormatted(true);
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
     * Reads until the server publishes that the Java file is formatted, or that it is not.
     */
    private void awaitFormatted(boolean formatted) throws IOException {
        while (true) {
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) head.append((char) fromServer.read());
            int length = Integer.parseInt(head.substring(head.indexOf(":") + 1).strip());
            Map<String, Object> m = Json.object(
                    new String(fromServer.readNBytes(length), StandardCharsets.UTF_8), "test"
            );
            if (!"textDocument/publishDiagnostics".equals(m.get("method"))) continue;
            Map<?, ?> params = (Map<?, ?>) m.get("params");
            if (!java.equals(params.get("uri"))) continue;
            boolean found = ((List<?>) params.get("diagnostics"))
                    .stream()
                    .anyMatch(d -> "format/JavaFormat".equals(((Map<?, ?>) d).get("code")));
            if (found != formatted) return;
        }
    }

    @Test
    void unsavedSettingsCountAndDiscardedOnesDoNot() throws IOException {
        text("didOpen", settings, "{}\n");
        text("didChange", settings, TWO);
        awaitFormatted(false);
        text("didClose", settings, "");
        awaitFormatted(true);
    }

    @Test
    void invalidSettingsLeaveTheLastValidOnes() throws IOException {
        text("didOpen", settings, "{}\n");
        text("didChange", settings, TWO);
        awaitFormatted(false);
        text("didChange", settings, "{ \"java\": { \"indentWidth\": ");
        text("didChange", java, FOUR + "\n");
        awaitFormatted(false);
        text("didChange", settings, "{}\n");
        text("didChange", java, FOUR);
        awaitFormatted(true);
    }

    @Test
    void changesOutsideTheEditorAreNoticedWithoutBeingTold() throws IOException {
        Files.writeString(dir.resolve("jpm-format.jsonc"), TWO);
        awaitFormatted(false);
        Files.writeString(dir.resolve("shared.jsonc"), "{}\n");
        Files.writeString(dir.resolve("jpm-format.jsonc"), "{ \"extends\": \"shared.jsonc\" }\n");
        awaitFormatted(true);
        Files.writeString(dir.resolve("shared.jsonc"), TWO);
        awaitFormatted(false);
    }

    @Test
    void anEditorconfigCountsAsSoonAsItIsThere() throws IOException {
        Files.writeString(dir.resolve(".editorconfig"), "[*.java]\nindent_style = space\nindent_size = 2\n");
        awaitFormatted(false);
    }
}
