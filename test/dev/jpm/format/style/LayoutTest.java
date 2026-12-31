package dev.jpm.format.style;

import dev.jpm.format.api.RuleTester;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The layout engine ({@link Layout}) with the rest of the {@code jpm} style, as {@code jpm format} runs them. The cases in
 * {@code test/assets/jpm/layout} are unformatted code ({@code .input}) and what becomes of it ({@code .output});
 * {@code UPDATE_DOCS=1 jpm test} writes the outputs anew.
 */
class LayoutTest {
    private static final Path SAMPLES = Path.of("test/assets/jpm/layout");

    private static RuleTester jpm() {
        return JpmStyleTest.jpm("{}");
    }

    @TestFactory
    Stream<DynamicTest> formatsTheSamples() throws IOException {
        List<DynamicTest> tests = new ArrayList<>();
        try (Stream<Path> files = Files.list(SAMPLES)) {
            for (Path input : files.filter(p -> p.toString().endsWith(".input")).sorted().toList()) {
                String name = input.getFileName().toString().replaceFirst("\\.input$", "");
                Path output = input.resolveSibling(name + ".output");
                tests.add(DynamicTest.dynamicTest(name, () -> {
                    String in = Files.readString(input, StandardCharsets.UTF_8);
                    JpmStyleTest.doesNotCrash(in);
                    if (System.getenv("UPDATE_DOCS") != null) Files.writeString(output, jpm().format(in));
                    String expected = Files.readString(output, StandardCharsets.UTF_8);
                    jpm().assertFormats(in, expected);
                    jpm().assertFormats(expected, expected);
                    String crlf = expected.replace("\n", "\r\n");
                    assertEquals(crlf, jpm().format(in.replace("\n", "\r\n")), name + " with CRLF");
                }));
            }
        }
        assertEquals(34, tests.size());
        return tests.stream();
    }

    @Test
    void literalsJavacFoldsAreStillSpacedAsOperators() {
        jpm().assertFormats(
                """
                        class A {
                            int f() {
                                String s = "a"+"b"
                                +"c";
                                return-1;
                            }
                        }
                        """,
                """
                        class A {
                            int f() {
                                String s = "a" + "b"
                                        + "c";
                                return -1;
                            }
                        }
                        """
        );
    }

    @Test
    void argumentsOfAChainAreIndentedFromWhereTheChainStarts() {
        jpm().assertFormats(
                """
                        class A {
                            Object o =
                                  new Lookup(
                                    new String[][]{
                                      {"a", "b"},
                                  }).with(
                                    new Lookup(X)
                                  ).with(
                                    Y
                                );
                        }
                        """,
                """
                        class A {
                            Object o = new Lookup(new String[][]{
                                {"a", "b"},
                            })
                                    .with(
                                            new Lookup(X)
                                    )
                                    .with(
                                            Y
                                    );
                        }
                        """
        );
    }

    @Test
    void multilineConditionsAreIndentedFromTheirFirstLine() {
        jpm().assertFormats(
                """
                        class A {
                            boolean f() {
                                if (!allowSigns
                                        && (c == 'd'
                                        || c == 'D')) {
                                    return
                                            a &&
                                            b;
                                }
                                return x
                                        && m(chars,
                                        pos);
                            }
                        }
                        """,
                """
                        class A {
                            boolean f() {
                                if (!allowSigns
                                        && (c == 'd'
                                                || c == 'D')) {
                                    return a
                                            && b;
                                }
                                return x
                                        && m(chars,
                                                pos);
                            }
                        }
                        """
        );
    }

    @Test
    void enumConstantsWithAnnotationsAndDocs() {
        jpm().assertFormats(
                """
                        enum E {
                        /** One. */
                        @Deprecated
                        ONE,
                        @API(status = STABLE) TWO;
                        }
                        """,
                """
                        enum E {
                            /** One. */
                            @Deprecated
                            ONE,
                            @API(status = STABLE) TWO;
                        }
                        """
        );
    }

    @Test
    void modulesPackagesAndInitializers() {
        jpm().path("module-info.java").assertFormats(
                "module a.b {\nexports a.b;\n    requires   c;\n}\n",
                "module a.b {\n    exports a.b;\n    requires c;\n}\n"
        );
        jpm().path("package-info.java").assertFormats(
                "@NullMarked\npackage p;\nimport a.NullMarked;\n",
                "@NullMarked\npackage p;\n\nimport a.NullMarked;\n"
        );
        jpm().assertFormats("class A {\n    static {}\n}\n", "class A {\n    static {\n    }\n}\n");
    }

    @Test
    void textBlocksMoveAsAWhole() {
        jpm().assertFormats(
                """
                        class A {
                            String s = \"""
                          one
                            two
                          \""";
                        }
                        """,
                """
                        class A {
                            String s = \"""
                                    one
                                      two
                                    \""";
                        }
                        """
        );
    }
}
