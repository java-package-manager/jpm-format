package dev.jpm.format;

import dev.jpm.format.api.Finding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The rule {@code ObsoleteApiUsage}, on classes with obsolete members of every kind, as sources and as a library.
 */
class ObsoleteApiUsageTest {
    private static final String STATUS = """
            package lib;

            public interface Status {
                @interface Obsolete { String since() default ""; }
            }
            """;

    private static final String API = """
            package p;

            import lib.Status;

            public class Api {
                @Status.Obsolete(since = "1.2") public int field;
                @Status.Obsolete public Api() {}
                public Api(String s) {}
                @Status.Obsolete public void old(String s) {}
                @Status.Obsolete @Deprecated public void both() {}
                public void fine() { old(""); }
                public interface I { @Status.Obsolete void i(); }
                @Status.Obsolete public static class Old {}
            }
            """;

    private static final String USE = """
            package q;
            import p.Api;
            import p.Api.Old;
            class Use {
                Old o;
                void f(Api a) {
                    a.old("");
                    a.field = 1;
                    new Api();
                    a.both();
                    a.fine();
                    java.util.function.Consumer<String> c = a::old;
                }
                @SuppressWarnings("ObsoleteApiUsage") void g(Api a) { a.old(""); }
                void h(Api a) {
                    //noinspection ObsoleteApiUsage
                    a.old("");
                }
                @Deprecated void j(Api a) { a.old(""); }
            }
            class Impl implements Api.I { public void i() {} }
            class Implicit extends Api {}
            """;

    private static final List<String> FOUND = List.of(
            "5:5 'Old' is obsolete",
            "7:11 'old(String)' is obsolete",
            "8:11 'field' is obsolete since 1.2",
            "9:13 'Api()' is obsolete",
            "12:52 'old(String)' is obsolete",
            "22:7 'Api()' is obsolete"
    );

    @TempDir
    Path dir;

    private Path write(String file, String text) throws IOException {
        Path f = dir.resolve(file);
        Files.createDirectories(f.getParent());
        return Files.writeString(f, text);
    }

    private List<String> findings(List<Path> libraries) throws IOException {
        Path src = dir.resolve("src");
        write("src/q/Use.java", USE);
        Project project = new Project(src, List.of(new Project.Module(src, List.of(src), libraries)), null);
        Registry registry = Registry.builtins();
        Engine engine = new Engine(project, Config.of(src, Json.object("{}", "test"), registry.rules), registry, true,
                w -> {
                });
        String rule = "suspicious/ObsoleteApiUsage ";
        return engine.run("q/Use.java", USE, Engine.Mode.CHECK)
                .findings()
                .stream()
                .map(Finding::brief)
                .filter(f -> f.contains(rule))
                .map(f -> f.replace(rule, ""))
                .toList();
    }

    @Test
    void usesOfSources() throws IOException {
        write("src/lib/Status.java", STATUS);
        write("src/p/Api.java", API);
        assertEquals(FOUND, findings(List.of()));
    }

    @Test
    void usesOfALibraryWithAndWithoutTheAnnotationsClass() throws IOException {
        Path status = write("lib/lib/Status.java", STATUS),
                api = write("lib/p/Api.java", API),
                out = dir.resolve("out");
        assertEquals(
                0,
                ToolProvider.getSystemJavaCompiler()
                        .run(null, null, null, "-d", out.toString(), status.toString(), api.toString())
        );
        assertEquals(FOUND, findings(List.of(out)));
        Files.delete(out.resolve("lib/Status$Obsolete.class"));
        Files.delete(out.resolve("lib/Status.class"));
        assertEquals(FOUND, findings(List.of(out)), "a library's annotations are often not on the classpath");
    }
}
