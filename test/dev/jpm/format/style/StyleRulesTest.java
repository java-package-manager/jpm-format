package dev.jpm.format.style;

import dev.jpm.format.api.RuleTester;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        String formatted = assertTimeout(
                Duration.ofSeconds(5), () -> RuleTester.of(new MemberBlankLines()).format(in.toString())
        );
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
                class A {
                }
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
                        public record R(int a)
                                implements Runnable {
                            public static final class Two {
                            }

                            static final int A = 1,
                                    B = 2;

                            void run() {
                                final var x = 1;
                            }

                            R {
                                if (a < 0) throw new IllegalArgumentException();
                            }
                        }
                        """
        );
    }

    @Test
    void javadocOfLocalAndAnonymousClassesAndInitializersIsLeftAsWritten() {
        String code = """
                class A {
                    /** Init. */
                    static {
                    }

                    void m() {
                        Object o = new Object() {
                            /**
                             * Anonymous.
                             * @param a  the a
                             */
                            void n(int a) {
                            }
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
                            void f(int a) {
                            }
                        }
                        """
        );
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
                             * @since 1
                             */
                            void f() {
                            }
                        }
                        """
        );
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

                        class A {
                        }
                        """
        );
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

                        class A {
                        }
                        """
        );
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
                             * @param a   the first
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
                        """
        );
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
                            void m() {
                            }
                        }
                        """
        );
    }

    @Test
    void blankLinesAtTheEndOfAFile() {
        jpm().assertFormats("class A {}\n\n", "class A {\n}\n\n");
        jpm().assertFormats("class A {\n}\n  \n\n\n\n", "class A {\n}\n\n");
    }

    @Test
    void nonSealedStaysOneWord() {
        String code = """
                sealed interface A permits B, C.X {
                }

                public non-sealed interface B extends A {
                }

                class C {
                    public static non-sealed class X implements A {
                    }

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
                            ) {
                            }
                        }
                        """
        );
    }

    @Test
    void maxBlankLinesIsConfigurable() {
        String in = "class A {\n    int a;\n\n\n\n\n    int b;\n}\n";
        assertEquals(
                "class A {\n    int a;\n\n    int b;\n}\n",
                jpm().config("{\"java\": {\"maxBlankLines\": 1}}").format(in)
        );
        assertEquals(
                "class A {\n    int a;\n\n\n\n    int b;\n}\n",
                jpm().config("{\"java\": {\"maxBlankLines\": 3}}").format(in)
        );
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

                            void f() {
                            }

                            /** Docs. */
                            @Deprecated
                            void g() {
                            }

                            // a comment
                            class Inner {
                            }

                            static {
                            }

                            enum E {
                                X, Y;

                                void m() {
                                }
                            }

                            record R(int x, int y) {
                                R {
                                }
                            }
                        }
                        """
        );
    }

    @Test
    void crlfFilesStayCrlf() {
        String out = jpm().format("class A {\r\n    void f() {}\r\n\r\n\r\n    int x;\r\n}\r\n");
        assertEquals("class A {\r\n    void f() {\r\n    }\r\n\r\n    int x;\r\n}\r\n", out);
    }

    @Test
    void theirOutputPassesCheck() {
        RuleTester all = RuleTester.withBuiltins();
        String formatted = all.format("class A { void f() {}\n\n\n    /** D. */ void g() {} }");
        assertEquals(List.of(), all.findings(formatted));
    }

    @Test
    void blankLinesBetweenJavadocTagsAreRemoved() {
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
                             * @return the sum
                             * @since 1.0
                             */
                            int add(int a) {
                                return a;
                            }
                        }
                        """
        );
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
                            //TODO later
                            int a = 1; //$NON-NLS-1$
                            // already spaced
                            int b;
                        }
                        """
        );
    }

    @Test
    void emptyBodiesTakeTwoLinesExceptThoseOfArraysAndEnums() {
        jpm().assertFormats(
                """
                        class A {
                            static {}
                            void f(boolean b) {

                            }
                            void g(boolean b) {
                                if (b) {} else if (!b) {} else {}
                                try {} catch (Exception e) {} finally {}
                                Runnable r = () -> {};
                                Object o = new Object() {};
                                int[] none = {};
                            }
                            enum E {}
                        }
                        """,
                """
                        class A {
                            static {
                            }

                            void f(boolean b) {
                            }

                            void g(boolean b) {
                                if (b) {
                                } else if (!b) {
                                } else {
                                }
                                try {
                                } catch (Exception e) {
                                } finally {
                                }
                                Runnable r = () -> {
                                };
                                Object o = new Object() {
                                };
                                int[] none = {};
                            }

                            enum E {}
                        }
                        """
        );
    }

    @Test
    void anEmptyBodyAfterAWrappedConditionClosesUnderItsStatement() {
        String name = "aConditionWithALongName".repeat(3);
        String in = "class A {\n    void f() {\n        if (%s && %s) {} else {}\n    }\n}\n".formatted(name, name);
        String out =
                "class A {\n    void f() {\n        if (%s\n                && %s) {\n        } else {\n        }\n    "
                        + "}\n}\n";
        jpm().assertFormats(in, out.formatted(name, name));
    }

    @Test
    void blankLinesAtTheStartAndTheEndOfABlockStayAlsoNextToDividedText() {
        String words = "some words of text ".repeat(8);
        String in = "class A {\n    void f() {\n\n\n        //%s\n        g(\"%s\");\n\n    }\n}\n".formatted(words,
                words);
        String out = jpm().format(in);
        assertEquals(out, jpm().format(out));
        assertTrue(out.startsWith("class A {\n    void f() {\n\n        //some words"), out);
        assertTrue(out.contains("\n        //") && !out.contains("// "), out);
        assertTrue(out.contains("g(\"" + words + "\");"), out);
        assertTrue(out.endsWith(";\n\n    }\n}\n"), out);
        String more = "class A {\n    void f() {\n\n\n        g();\n    }\n}\n";
        JpmStyleTest.jpm("{\"java\": {\"maxBlankLines\": 2}}").assertFormats(more, more);
    }

    @Test
    void parametersAndArgumentsThatDoNotFitShareLines() {
        jpm().assertFormats(
                """
                        class CharacterDamageEvent {
                            public CharacterDamageEvent(final Character character, final Player viewer, final DamageSource source, final double damage) {
                                Preconditions.checkArgument(points.stream().map(Location::getWorld).allMatch(Objects::nonNull), "World cannot be null");
                            }
                            <T> ClickAction<T> create(final ActionType<T> actionType, final EnumSet<ClickType> clickTypes, final T input, final Consumer<ClickAction<T>> configurator) throws IOException;
                        }
                        """,
                """
                        class CharacterDamageEvent {
                            public CharacterDamageEvent(
                                    final Character character, final Player viewer, final DamageSource source, final double damage
                            ) {
                                Preconditions.checkArgument(points.stream().map(Location::getWorld).allMatch(Objects::nonNull),
                                        "World cannot be null");
                            }

                            <T> ClickAction<T> create(
                                    final ActionType<T> actionType, final EnumSet<ClickType> clickTypes,
                                    final T input, final Consumer<ClickAction<T>> configurator
                            ) throws IOException;
                        }
                        """
        );
    }

    @Test
    void theValuesOfAFormatStringShareALineAfterIt() {
        jpm().assertFormats(
                """
                        class A {
                            void f() {
                                log.info("Imported {} users from {} in {}, which is a message that is long enough to break", count, source.name(), time);
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                log.info("Imported {} users from {} in {}, which is a message that is long enough to break",
                                        count, source.name(), time);
                            }
                        }
                        """
        );
    }

    @Test
    void lineBreaksBetweenPartsStayWhileTheLinesFit() {
        String code = """
                class A {
                    static final Plugin LUCKPERMS = new Plugin("LuckPerms", "LuckPerms-Bukkit-5.5.95.jar",
                            "https://example.com/data/versions/LuckPerms-Bukkit-5.5.95.jar", "SHA-512",
                            "4d9fab157dafa710fb3277b2b5ade1d01590e14cef17e0210acc36360aa3d5a0987d5878424c8c4f643ea1922870c63e");

                    record Style(
                            Billboard billboard, Vector3fc scale, @Nullable Brightness brightness,
                            @Nullable Color background, boolean shadowed, boolean seeThrough, TextAlignment alignment,
                            int textOpacity, @Nullable Color glowColor
                    ) {
                    }

                    Effect<?> f() {
                        final var type = provider instanceof Wrapper ? "service wrapper"
                                : provider instanceof Controller ? "controller that has a name which is long" : null;
                        if (type != null) plugin.getComponentLogger().info("Unregistered {} for {} - {} ({})", type,
                                event.getProvider().getPlugin().getName(),
                                event.getProvider().getPriority().name());
                        return Effect.all(holders.map(holder -> {
                            return holder.get();
                        }).toList()).tap(found -> found.clear());
                    }
                }
                """;
        jpm().assertFormats(code, code);
    }

    @Test
    void aChainStaysOnTheLinesItHasAndOneWithoutAnyStaysOnOneThatFits() {
        String code = """
                class A {
                    Object f() {
                        users.stream()
                                .filter(User::active)
                                .toList();
                        return controller.getAccount(accountId).exists().map(exists -> exists).orElseGet(() -> null).get();
                    }
                }
                """;
        jpm().assertFormats(code, code);
    }

    @Test
    void lineBreaksStayAlsoInWhatFitsOnALine() {
        jpm().assertFormats(
                """
                        class A {
                            void f(int a,
                                   int b) {
                                call(a,
                                        b);
                                g(a, bar(
                                        b
                                ));
                                boolean c = a > 1
                                        && b > 1;
                                call(a,
                                        () -> {
                                            g();
                                        });
                            }
                        }
                        """,
                """
                        class A {
                            void f(
                                    int a,
                                    int b
                            ) {
                                call(a,
                                        b);
                                g(a, bar(
                                        b
                                ));
                                boolean c = a > 1
                                        && b > 1;
                                call(a, () -> {
                                    g();
                                });
                            }
                        }
                        """
        );
    }

    @Test
    void severalArgumentsWithBlocksKeepTheirLines() {
        String code = """
                class A {
                    Map<String, Runnable> hooks = Map.ofEntries(
                            Map.entry("one", () -> {
                                one();
                            }),
                            Map.entry("two", () -> {
                                two();
                            })
                    );
                }
                """;
        jpm().assertFormats(code, code);
    }

    @Test
    void descriptionsOfParametersAndExceptionsStartInOneColumnEach() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             * Adds.
                             * @param a  the first
                             * @param total the sum, which goes on
                             *   to the next line
                             *
                             *   and after a blank one
                             * @param <T> one of
                             *   <ul>
                             *     <li>this
                             *   </ul>
                             * @param code <pre>
                             *   int x;
                             * </pre>
                             * @param none
                             * @return the result, also
                             *     continued
                             * @throws IllegalArgumentException if a is negative
                             * @throws NullPointerException
                             *     if total is null */
                            <T> int add(int a, int total, T code, int none) {
                                return a + total;
                            }
                        }
                        """,
                """
                        class A {
                            /**
                             * Adds.
                             *
                             * @param a     the first
                             * @param total the sum, which goes on
                             *              to the next line
                             *              <p>
                             *              and after a blank one
                             * @param <T>   one of
                             *              <ul>
                             *                <li>this
                             *              </ul>
                             * @param code  <pre>
                             *   int x;
                             * </pre>
                             * @param none
                             * @return the result, also
                             * continued
                             * @throws IllegalArgumentException if a is negative
                             * @throws NullPointerException     if total is null
                             */
                            <T> int add(int a, int total, T code, int none) {
                                return a + total;
                            }
                        }
                        """
        );
    }

    @Test
    void aRecordsComponentsBreakBeforeWhatItImplements() {
        jpm().assertFormats(
                """
                        public record SimpleNotification<T>(NotificationTrigger trigger, NotificationType<T> type, T input) implements Notification<T> {
                            record Two(NotificationTrigger trigger, NotificationType<String> type, String input) implements Notification<String>, Comparable<Two> {}
                            record Three(NotificationTrigger trigger, String input) implements Notification<String>, Comparable<Three>, java.io.Serializable, java.util.concurrent.Callable<String> {}
                            record Fits(String input) implements Notification<String>, Comparable<Fits> {}
                        }
                        """,
                """
                        public record SimpleNotification<T>(
                                NotificationTrigger trigger, NotificationType<T> type, T input
                        ) implements Notification<T> {
                            record Two(
                                    NotificationTrigger trigger, NotificationType<String> type, String input
                            ) implements Notification<String>, Comparable<Two> {
                            }

                            record Three(
                                    NotificationTrigger trigger, String input
                            ) implements
                                    Notification<String>,
                                    Comparable<Three>,
                                    java.io.Serializable,
                                    java.util.concurrent.Callable<String> {
                            }

                            record Fits(String input) implements Notification<String>, Comparable<Fits> {
                            }
                        }
                        """
        );
    }

    @Test
    void javadocTagsAreSortedAndParagraphsSeparated() {
        jpm().assertFormats(
                """
                        class A {
                            /**
                             * Like {@link A#f(int,int)}.
                             *
                             *   More text.
                             *
                             * <pre>
                             *   a
                             *
                             *     @Override
                             * </pre>
                             * @since 1
                             *
                             * @see A#f(int,String)
                             * @exception F y
                             *
                             * @custom x
                             *
                             *   second paragraph
                             * @return z, which is {@code a
                             *     b}
                             * @param a b {@code c
                             *     d}
                             * @throws Longer
                             *     x
                             */
                            int f(int a) {
                                return 1;
                            }

                            /** Like {@link A#f(int,int)}. */
                            int g;

                            /**
                             * {@snippet :
                             *
                             *   @Override
                             *   void a() {
                             *
                             *   }
                             * }
                             * @since 1
                             */
                            int[] h = new int[] {1, 2};
                        }
                        """,
                """
                        class A {
                            /**
                             * Like {@link A#f(int, int)}.
                             * <p>
                             * More text.
                             *
                             * <pre>
                             *   a
                             *
                             *     @Override
                             * </pre>
                             *
                             * @param a b {@code c
                             *          d}
                             * @return z, which is {@code a
                             * b}
                             * @throws F      y
                             * @throws Longer x
                             * @custom x
                             * <p>
                             * second paragraph
                             * @see A#f(int, String)
                             * @since 1
                             */
                            int f(int a) {
                                return 1;
                            }

                            /** Like {@link A#f(int, int)}. */
                            int g;

                            /**
                             * {@snippet :
                             *
                             *   @Override
                             *   void a() {
                             *
                             *   }
                             * }
                             *
                             * @since 1
                             */
                            int[] h = new int[]{1, 2};
                        }
                        """
        );
    }
}
