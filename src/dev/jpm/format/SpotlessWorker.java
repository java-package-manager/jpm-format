package dev.jpm.format;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spotless's steps for the native image, which cannot load their jars: one JVM ({@link NativeImage}) runs them all,
 * started when the first file needs one, so a run that formats no such file starts no JVM. The image writes a
 * request per line to the JVM's standard input, a JSON object with the project root, the step, the file and its
 * text; the JVM answers on its standard output with a line {@code {"text": ...}}, or {@code {"error": ...}} with
 * {@code "fatal": true} for a {@link FormatException} and {@code "unavailable": true} for a step whose jars cannot be
 * had. It ends when its standard input closes, as it does when the
 * image exits.
 */
final class SpotlessWorker {
    /**
     * The argument that makes {@link Main} a worker.
     */
    static final String FLAG = "--spotless-worker";

    private static Process process;
    private static BufferedWriter requests;
    private static BufferedReader answers;

    private SpotlessWorker() {
    }

    /**
     * A step that runs in the worker.
     */
    static SpotlessSteps.Fn fn(Path root, SpotlessSteps.Step step) {
        return (text, file) -> format(root, step, text, file);
    }

    private static synchronized String format(Path root, SpotlessSteps.Step step, String text, File file)
            throws IOException {
        if (process == null || !process.isAlive()) start();
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("root", root.toString());
        req.put("step", step.name());
        req.put("version", step.version());
        req.put("options", step.options());
        req.put("file", file.toString());
        req.put("text", text);
        requests.write(Json.write(req));
        requests.newLine();
        requests.flush();
        String line = answers.readLine();
        if (line == null) throw new IOException("the JVM that runs Spotless's steps stopped");
        Map<String, Object> answer = Json.object(line, "the Spotless worker's answer");
        if (answer.get("error") instanceof String error) {
            if (Boolean.TRUE.equals(answer.get("unavailable"))) throw new NativeTools.Unavailable(error);
            if (Boolean.TRUE.equals(answer.get("fatal"))) throw new FormatException(error);
            throw new IllegalStateException(error);
        }
        return (String) answer.get("text");
    }

    private static void start() throws IOException {
        String what = "Spotless's steps (Kotlin, Groovy, Gherkin and the steps in \"files\")";
        NativeImage.Jvm jvm = NativeImage.jvm(what);
        List<String> cmd = Main.jvm(jvm.classpath(), jvm.javaOrJdk());
        cmd.add(FLAG);
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT);
        pb.environment().put("JPM_FORMAT_CHILD", "1");
        process = pb.start();
        requests = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        answers = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    }

    /**
     * The worker: answers requests until its standard input closes. What the steps print goes to standard error.
     */
    @SuppressWarnings("unchecked")
    static int serve() throws IOException {
        PrintStream out = System.out;
        System.setOut(System.err);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        Map<String, SpotlessSteps.Fn> made = new HashMap<>();
        for (String line; (line = in.readLine()) != null; ) {
            Map<String, Object> answer = new LinkedHashMap<>();
            try {
                Map<String, Object> req = Json.object(line, "a Spotless worker request");
                Path root = Path.of((String) req.get("root"));
                SpotlessSteps.Step step = new SpotlessSteps.Step(
                        (String) req.get("step"),
                        (String) req.get("version"),
                        (Map<String, Object>) req.get("options")
                );
                SpotlessSteps.Fn fn = made.computeIfAbsent(
                        root + "\n" + step, k -> SpotlessSteps.factory.apply(root, step)
                );
                answer.put("text", fn.format((String) req.get("text"), new File((String) req.get("file"))));
            } catch (NativeTools.Unavailable e) {
                answer.put("error", e.getMessage());
                answer.put("unavailable", true);
            } catch (FormatException e) {
                answer.put("error", e.getMessage());
                answer.put("fatal", true);
            } catch (Exception e) {
                Throwable cause = e;
                while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                answer.put("error", cause.getMessage() == null ? cause.toString() : cause.getMessage());
            }
            w.write(Json.write(answer));
            w.newLine();
            w.flush();
        }
        return 0;
    }
}
