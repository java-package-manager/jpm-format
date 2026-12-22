package dev.jpm.format.style;

import dev.jpm.format.api.RuleTester;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/**
 * The rules of the {@code jpm} style around the layout engine, as {@code jpm format} runs them.
 */
class StyleRulesTest {
    private static RuleTester jpm() {
        return JpmStyleTest.jpm("{}");
    }

    @Test
    void aClassWithThousandsOfDocumentedMembersGetsItsBlankLinesInLinearTime() {
        StringBuilder in = new StringBuilder("class A {\n"), out = new StringBuilder("class A {\n");
        for (int k = 0; k < 20000; k++) {
            String member = "    // m" + k + "\n    /** Doc " + k + ". */\n    void m" + k + "() {\n    }\n";
            in.append(member);
            out.append(member.replace("    /**", "\n    /**"));
        }
        in.append("}\n");
        out.append("}\n");
        String formatted =
                assertTimeout(Duration.ofSeconds(5), () -> RuleTester.of(new MemberBlankLines()).format(in.toString()));
        assertEquals(out.toString(), formatted);
    }

    @Test
    void anAnnotationInPreIsNotABlockTag() {
        String javadoc = """
                /**
                 * Use it like this:
                 * <pre>{@code
                 * @Override
                 * public void onEnable() {
                 *     context.ready();
                 * }
                 *
                 * @Override
                 * public void onDisable() {
                 * }
                 * }</pre>
                 *
                 * @since 1
                 */
                class A {}
                """;
        jpm().assertFormats(javadoc, javadoc);
    }

    @Test
    void aDeclarationsModifiersTypeAndNameAreJoined() {
        jpm().assertFormats(
                """
                        public
                        record
                        R(int a)
                                implements Runnable {
                            public static
                            final class Two {
                            }

                            static final int A = 1,
                                    B = 2;

                            void
                            run() {
                                final var
                                        x = 1;
                            }

                            R {
                                if (a < 0) throw new IllegalArgumentException();
                            }
                        }
                        """,
                """
                        public record R(int a) implements Runnable {
                            public static final class Two {}

                            static final int A = 1, B = 2;

                            void run() {
                                final var x = 1;
                            }

                            R {
                                if (a < 0) throw new IllegalArgumentException();
                            }
                        }
                        """);
    }

    @Test
    void javadocOfLocalAndAnonymousClassesAndInitializersIsLeftAsWritten() {
        String code = """
                class A {
                    /** Init. */
                    static {}

                    void m() {
                        Object o = new Object() {
                            /**
                             * Anonymous.
                             * @param a  the a
                             */
                            void n(int a) {}
                        };
                        class Local {
                            /** Local. */
                            int h;
                        }
                        /** Variable. */
                        int x = 1;
                    }
                }
                """;
        jpm().assertFormats(code, code);
    }

    @Test
    void javadocTagsIndentedOrAfterPreWithAttributesAndLinesWithoutASpace() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             *Text.
                             *
                             * <pre class="code">
                             * x
                             *
                             * y
                             * </pre>
                             *
                             * @param a  the a
                             *  @since 1
                             */
                            void f(int a) {
                            }
                        }
                        """,
                """
                        class A {
                            /**
                             * Text.
                             *
                             * <pre class="code">
                             * x
                             *
                             * y
                             * </pre>
                             *
                             * @param a the a
                             * @since 1
                             */
                            void f(int a) {}
                        }
                        """);
    }

    @Test
    void oneBlankLineBeforeJavadocTags() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             * Text.
                             *
                             *
                             * @since 1
                             */
                            void f() {
                            }
                        }
                        """,
                """
                        class A {
                            /**
                             * Text.
                             *
                             *
                             * @since 1
                             */
                            void f() {}
                        }
                        """);
    }

    @Test
    void blankLinesBetweenImportsFollowTheImportLayout() {
        jpm().assertFormats(
                """
                        import a.A;

                        import a.B;
                        import java.util.List;


                        import javax.X;
                        import org.Y;
                        import static a.A.f;
                        import java.util.Map;

                        class A {
                        }
                        """,
                """
                        import a.A;
                        import a.B;

                        import java.util.List;
                        import javax.X;

                        import org.Y;

                        import static a.A.f;

                        import java.util.Map;

                        class A {}
                        """);
    }

    @Test
    void importsWithACommentAfterThemGetTheirBlankLinesToo() {
        jpm().assertFormats(
                """
                        import a.A; // why

                        import a.B;
                        import java.util.List; // why
                        import org.Y;
                        // Section
                        import org.Z;

                        class A {
                        }
                        """,
                """
                        import a.A; // why
                        import a.B;

                        import java.util.List; // why

                        import org.Y;
                        // Section
                        import org.Z;

                        class A {}
                        """);
    }

    @Test
    void codeInPreAndInMarkdownKeepsItsIndentation() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             * @param a the first
                             * @param bcd as in
                             * <pre>
                             * if (x)
                             *     y();
                             * </pre>
                             */
                            int a;
                            /// Text.
                            /// ```
                            /// @A
                            /// ```
                            /// @param x y
                            int b;
                            //// Not Markdown.
                            //// @param x y
                            int c;
                        }
                        """,
                """
                        class A {
                            /**
                             * @param a the first
                             * @param bcd as in
                             * <pre>
                             * if (x)
                             *     y();
                             * </pre>
                             */
                            int a;
                            /// Text.
                            /// ```
                            /// @A
                            /// ```
                            ///
                            /// @param x y
                            int b;
                            //// Not Markdown.
                            //// @param x y
                            int c;
                        }
                        """);
    }

    @Test
    void aFirstMethodsJavadocAfterACommentGetsABlankLine() {
        jpm().assertFormats(
                """
                        class A {
                            // Section
                            /**
                             * Doc.
                             */
                            void m() {
                            }
                        }
                        """,
                """
                        class A {
                            // Section

                            /**
                             * Doc.
                             */
                            void m() {}
                        }
                        """);
    }

    @Test
    void blankLinesAtTheEndOfAFile() {
        jpm().assertFormats("class A {\n}\n\n", "class A {}\n\n");
        jpm().assertFormats("class A {\n}\n  \n\n\n\n", "class A {}\n\n");
    }

    @Test
    void nonSealedStaysOneWord() {
        String code = """
                sealed interface A permits B, C.X {}

                public non-sealed interface B extends A {}

                class C {
                    public static non-sealed class X implements A {}

                    int f(int non, int sealed) {
                        return non - sealed;
                    }
                }
                """;
        jpm().assertFormats(code, code);
    }

    @Test
    void parametersAfterACommentOnTheLineOfTheParenthesis() {
        jpm().assertFormats(
                """
                        class A {
                            void register( // why
                                int a,
                                int b
                            ) {
                            }
                        }
                        """,
                """
                        class A {
                            void register( // why
                                    int a,
                                    int b
                            ) {}
                        }
                        """);
    }

    @Test
    void maxBlankLinesIsConfigurable() {
        String in = "class A {\n    int a;\n\n\n\n\n    int b;\n}\n";
        assertEquals(
                "class A {\n    int a;\n\n    int b;\n}\n",
                jpm().config("{\"java\": {\"maxBlankLines\": 1}}").format(in));
        assertEquals(
                "class A {\n    int a;\n\n\n\n    int b;\n}\n",
                jpm().config("{\"java\": {\"maxBlankLines\": 3}}").format(in));
    }

    @Test
    void blankLinesAroundMembersComeBeforeTheirComments() {
        jpm().assertFormats(
                """
                        class A {
                            int a;
                            int b;
                            void f() {}
                            /** Docs. */
                            @Deprecated
                            void g() {}
                            // a comment
                            class Inner {}
                            static {}
                            enum E { X, Y; void m() {} }
                            record R(int x, int y) { R {} }
                        }
                        """,
                """
                        class A {
                            int a;
                            int b;

                            void f() {}

                            /** Docs. */
                            @Deprecated
                            void g() {}

                            // a comment
                            class Inner {}

                            static {}

                            enum E {
                                X, Y;

                                void m() {}
                            }

                            record R(int x, int y) {
                                R {}
                            }
                        }
                        """);
    }

    @Test
    void crlfFilesStayCrlf() {
        String out = jpm().format("class A {\r\n    void f() {}\r\n\r\n\r\n    int x;\r\n}\r\n");
        assertEquals("class A {\r\n    void f() {}\r\n\r\n    int x;\r\n}\r\n", out);
    }

    @Test
    void theirOutputPassesCheck() {
        RuleTester all = RuleTester.withBuiltins();
        String formatted = all.format("class A { void f() {}\n\n\n    /** D. */ void g() {} }");
        assertEquals(List.of(), all.findings(formatted));
    }

    @Test
    void blankLinesBetweenJavadocTagsAreKept() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             * Adds.
                             *
                             * @param a the first
                             *
                             * @return   the sum
                             *
                             *
                             * @since 1.0
                             */
                            int add(int a) {
                                return a;
                            }
                        }
                        """,
                """
                        class A {
                            /**
                             * Adds.
                             *
                             * @param a the first
                             *
                             * @return the sum
                             *
                             *
                             * @since 1.0
                             */
                            int add(int a) {
                                return a;
                            }
                        }
                        """);
    }

    @Test
    void lineCommentsKeepTheirTextRightAfterTheSlashes() {
        jpm().assertFormats(
                """
                        class A {
                            //TODO later
                            int a = 1; //$NON-NLS-1$
                            // already spaced
                            int b;
                        }
                        """,
                """
                        class A {
                            // TODO later
                            int a = 1; //$NON-NLS-1$
                            // already spaced
                            int b;
                        }
                        """);
    }
}
