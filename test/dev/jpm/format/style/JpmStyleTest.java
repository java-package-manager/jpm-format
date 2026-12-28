package dev.jpm.format.style;

import dev.jpm.format.api.RuleTester;
import dev.jpm.format.rules.JavaFormat;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code jpm} style (ADR 0012): {@link Breaks}, {@link LongText} and {@link ModifierOrder}, with the rules after them.
 */
class JpmStyleTest {
    static RuleTester jpm(String config) {
        return RuleTester.of(
                        new ModifierOrder(),
                        new JavaFormat(),
                        new EmptyBodies(),
                        new MemberBlankLines(),
                        new KeepBlankLines(),
                        new JavadocLayout(),
                        new LineCommentSpacing(),
                        new ImportBlankLines()
                )
                .config(config);
    }

    /**
     * Fails if a formatter does, whose changes {@code jpm format} drops.
     */
    static void doesNotCrash(String in) {
        for (var f : jpm("{}").check(in)) assertNotEquals("RuleCrash", f.rule(), f.message());
    }

    private static void formats(String in, String out) {
        doesNotCrash(in);
        jpm("{}").assertFormats(in, out);
        jpm("{}").assertFormats(out, out);
    }

    private static String asset(String name) throws IOException {
        try (var in = JpmStyleTest.class.getClassLoader().getResourceAsStream("jpm/" + name)) {
            assertTrue(in != null, name + " is not on the test classpath");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theWholeStyle() throws IOException {
        String in = asset("style.input"), out = asset("style.output");
        formats(in, out);
        assertEquals(out.replace("\n", "\r\n"), jpm("{}").format(in.replace("\n", "\r\n")), "with CRLF");
    }

    @Test
    void formattingTwiceChangesNothingAtAnyWidth() throws IOException {
        for (String name : List.of("style.input", "layout/Arguments.input", "layout/WrappedArguments.input")) {
            for (int width = 40; width <= 160; width += 8) {
                RuleTester jpm = jpm("{\"java\": {\"lineWidth\": " + width + "}}");
                String once = jpm.format(asset(name));
                assertEquals(once, jpm.format(once), name + " at " + width);
            }
        }
    }

    @Test
    void whatIsSwitchedOffStaysAsWritten() {
        formats(
                """
                        class A {
                            // @formatter:off
                            int[] a = {1,0,
                                       0,1};
                            // @formatter:on
                            int b=1;
                        }
                        """,
                """
                        class A {
                            // @formatter:off
                            int[] a = {1,0,
                                       0,1};
                            // @formatter:on
                            int b = 1;
                        }
                        """
        );
    }

    @Test
    void commentsKeepTheirPlaceAndTheirMeaning() {
        formats(
                """
                        ///usr/bin/env jbang "$0" "$@" ; exit $?
                        //DEPS info.picocli:picocli:4.7.6
                        class A {
                            //why
                            int a = f(1, // one
                                    2);
                            //noinspection unused
                            int b;
                        }
                        """,
                """
                        ///usr/bin/env jbang "$0" "$@" ; exit $?
                        //DEPS info.picocli:picocli:4.7.6
                        class A {
                            //why
                            int a = f(1, // one
                                    2);
                            //noinspection unused
                            int b;
                        }
                        """
        );
    }

    @Test
    void caseLabelsAndSeveralVariables() {
        String in = """
                class A {
                    static final int FIRST_NAME_THAT_IS_LONG = 1, SECOND_NAME_THAT_IS_LONG = f(2, 3), THIRD_NAME_THAT_IS_LONG = 3, FOURTH;
                    int a = 1,
                            b;

                    int f(Object o) {
                        return switch (o) {
                            case "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliett", "kilo" -> 1;
                            case String s when s.length() > 10 && s.startsWith("something long") && !s.endsWith("something else") -> 2;
                            case Integer i when i > 1000 && i < 2000 && isSomethingThatHasALongName(i) || i > 3000 && i < 4000 && another(i) || i == 7 -> {
                                yield 3;
                            }
                            default -> 4;
                        };
                    }
                }
                """;
        formats(in, """
                class A {
                    static final int FIRST_NAME_THAT_IS_LONG = 1,
                            SECOND_NAME_THAT_IS_LONG = f(2, 3),
                            THIRD_NAME_THAT_IS_LONG = 3,
                            FOURTH;
                    int a = 1, b;

                    int f(Object o) {
                        return switch (o) {
                            case "alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliett", "kilo" ->
                                    1;
                            case String s when s.length() > 10 && s.startsWith("something long") && !s.endsWith("something else") -> 2;
                            case Integer i
                                    when i > 1000 && i < 2000 && isSomethingThatHasALongName(i)
                                            || i > 3000 && i < 4000 && another(i)
                                            || i == 7 -> {
                                yield 3;
                            }
                            default -> 4;
                        };
                    }
                }
                """);
    }

    @Test
    void anArraysElementsHaveAnIndentOfTheirOwn() {
        String in = "class A {\n    int[] a = {\n      1, 2,\n      3, 4\n    };\n}\n";
        jpm("{}").assertFormats(in, "class A {\n    int[] a = {\n        1, 2,\n        3, 4\n    };\n}\n");
        jpm("{\"java\": {\"arrayIndentWidth\": 8}}")
                .assertFormats(in, "class A {\n    int[] a = {\n            1, 2,\n            3, 4\n    };\n}\n");
        String wide = "class A {\n    int[] a = {1111111, 2222222, 3333333, 4444444};\n}\n";
        jpm("{\"java\": {\"arrayIndentWidth\": 6, \"lineWidth\": 40}}").assertFormats(
                wide,
                "class A {\n    int[] a = {\n          1111111, 2222222, 3333333,\n          4444444\n    };\n}\n"
        );
    }

    @Test
    void argumentsThatStartOnALineOfTheirOwnEndBeforeTheParenthesis() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 30}}");
        String own = "class A {\n    void f() {\n        call(\n                first, second,\n                third\n"
                + "        );\n    }\n}\n";
        narrow.assertFormats(own, own);
        narrow.assertFormats(own.replace("third\n        );", "third);"), own);
        String beside = "class A {\n    void f() {\n        call(first, second,\n                third);\n    }\n}\n";
        narrow.assertFormats(beside, beside);
        narrow.assertFormats(beside.replace("third);", "third\n        );"), beside);
        jpm("{\"java\": {\"lineWidth\": 60}}")
                .assertFormats(
                        "class A {\n    void f() {\n        aMethodWithALongerName(new Something(first, second, third, "
                                + "fourth));\n    }\n}\n",
                        "class A {\n    void f() {\n        aMethodWithALongerName(\n                new "
                                + "Something(first, second, third, fourth)\n        );\n    }\n}\n"
                );
    }

    @Test
    void tabsAndIndentsAreTheConfigs() {
        jpm("{\"java\": {\"useTabs\": true}}").assertFormats(
                "class A {\n  void f() {\n    g();\n  }\n}\n",
                "class A {\n\tvoid f() {\n\t\tg();\n\t}\n}\n"
        );
        jpm("{\"java\": {\"indentWidth\": 2}}").assertFormats(
                "class A {\n    void f() {\n        g();\n    }\n}\n",
                "class A {\n  void f() {\n    g();\n  }\n}\n"
        );
    }
}
