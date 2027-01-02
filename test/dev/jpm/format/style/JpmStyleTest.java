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
                    int a = 1,
                            b;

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
    void anAssignedCallStaysAfterTheEqualsSignWithItsArgumentsBelow() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 50}}");
        for (String call : List.of("new HologramClick", "HologramClick.of", "click")) {
            String start = "class A {\n    void f() {\n        final var click =", end = "    }\n}\n";
            String arguments = "(this, player, type, 0, null);\n";
            String out = start + " " + call + "(\n                this, player, type, 0, null\n        );\n" + end;
            narrow.assertFormats(start + "\n                " + call + arguments + end, out);
            narrow.assertFormats(start + " " + call + arguments + end, out);
            narrow.assertFormats(out, out);
        }
    }

    @Test
    void aValueStartsAfterTheEqualsSignIfItsFirstPartFits() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 50}}");
        String in = """
                class A {
                    void f() {
                        final var click =
                                aLongName.first(one).second(two);
                        var bounds = component.getParent().getBounds();
                        String name = ready ? first.name() : second.name();
                        boolean both =
                                first.isReady() && second.isReady();
                        String text = "a text that is too long to fit";
                        int one =
                                1;
                    }
                }
                """;
        String out = """
                class A {
                    void f() {
                        final var click = aLongName.first(one)
                                .second(two);
                        var bounds = component.getParent()
                                .getBounds();
                        String name = ready
                                ? first.name()
                                : second.name();
                        boolean both = first.isReady()
                                && second.isReady();
                        String text =
                                "a text that is too long to fit";
                        int one = 1;
                    }
                }
                """;
        narrow.assertFormats(in, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void overrideDeprecatedAndContractComeInThisOrder() {
        formats(
                """
                        class A {
                            @Contract(value = "null -> false", pure = true)
                            @Deprecated
                            @Override
                            final public boolean equals(Object o) {
                                return o == this;
                            }

                            @Deprecated
                            @SuppressWarnings("x")
                            @Override
                            @Contract(pure = true)
                            public int hashCode() {
                                return 1;
                            }
                        }
                        """,
                """
                        class A {
                            @Override
                            @Deprecated
                            @Contract(value = "null -> false", pure = true)
                            public final boolean equals(Object o) {
                                return o == this;
                            }

                            @Override
                            @SuppressWarnings("x")
                            @Deprecated
                            @Contract(pure = true)
                            public int hashCode() {
                                return 1;
                            }
                        }
                        """
        );
    }

    @Test
    void theOnlyCallThatDoesNotFitOnItsOwnLineEitherStays() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 50}}");
        String out = """
                class A {
                    void f() {
                        getLogger().debug(
                                aName, anotherName, oneMore
                        );
                        getLogger().debug(aName)
                                .debug(anotherName, last);
                    }
                }
                """;
        narrow.assertFormats("""
                class A {
                    void f() {
                        getLogger().debug(
                                aName, anotherName, oneMore);
                        getLogger().debug(aName)
                                .debug(anotherName, last);
                    }
                }
                """, out);
        narrow.assertFormats(out, out);
        formats(
                """
                        class A {
                            void f() {
                                getComponentLogger().debug("Added SuperPerms as backup permission provider and the spawn protection of the server (Lowest)");
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                getComponentLogger().debug(
                                        "Added SuperPerms as backup permission provider and the spawn protection of the server (Lowest)"
                                );
                            }
                        }
                        """
        );
    }

    @Test
    void aConditionalInAnotherIsFurtherInIfItsFirstValueDoesNotFollow() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 50}}");
        String out = """
                class A {
                    String s = isFirst
                            ? "one"
                            : isSecond
                                    ? "a value that is even long"
                                    : "another";
                    String t = isFirst
                            ? "one"
                            : isSecond ? "two"
                            : "a value that is long";
                }
                """;
        narrow.assertFormats("""
                class A {
                    String s = isFirst ? "one" : isSecond ? "a value that is even long" : "another";
                    String t = isFirst ? "one" : isSecond ? "two" : "a value that is long";
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void aCallAfterATextBlockStaysIfItFitsBeforeAnArgumentBelow() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 50}}");
        String code = """
                class A {
                    Object o = f(encode(\"""
                            {"textures":
                            1a4af718455d4a\""".getBytes(UTF_8)),
                            "dGVzdA==");
                }
                """;
        narrow.assertFormats(code, code);
    }

    @Test
    void aDescriptionAfterAnEmptyLineMovesUpToItsTag() {
        String out = """
                class A {
                    /**
                     * One.
                     *
                     * @implSpec Two
                     * three.
                     * <p>
                     * Four.
                     */
                    void a() {
                    }
                }
                """;
        formats("""
                class A {
                    /**
                     * One.
                     *
                     * @implSpec
                     *
                     * Two
                     * three.
                     *
                     * Four.
                     */
                    void a() {
                    }
                }
                """, out);
        formats(out, out);
    }

    @Test
    void lineBreaksThatDoNotHelpGo() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 60}}");
        String out = """
                class A {
                    void f() {
                        find(type).orElseThrow(() -> new Unsupported(
                                aName + anotherName + oneMoreName + x
                        ));
                        note(all.map(line -> line.size()).sum() + " lines");
                        run(x -> switch (x) {
                            case 1 -> 2;
                            default -> 3;
                        });
                        find(aLongType).orElseGet(
                                () -> holder.check(permission, name)
                        );
                        name.tap(value ->
                                check(value, "is not what was given"));
                    }
                }
                """;
        narrow.assertFormats("""
                class A {
                    void f() {
                        find(type).orElseThrow(() ->
                                new Unsupported(aName + anotherName + oneMoreName + x));
                        note(all.map(line ->
                                line.size()).sum() + " lines");
                        run(x ->
                                switch (x) {
                                    case 1 -> 2;
                                    default -> 3;
                                });
                        find(aLongType)
                                .orElseGet(() -> holder.check(permission, name));
                        name.tap(value ->
                                check(value, "is not what was given"));
                    }
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void aRecordWithOneComponentFillsLinesWithItsInterfaces() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 60}}");
        String out = """
                record Npc(Entity entity)
                        implements Character, Persistence, Viewers,
                        Equipment, Glowing {
                }
                """;
        narrow.assertFormats("""
                record Npc(Entity entity) implements Character, Persistence, Viewers, Equipment, Glowing {
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void aGuardOpensItsLastRecordPattern() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 60}}");
        String out = """
                class A {
                    void f(Object o) {
                        switch (o) {
                            case Item i when ready && first instanceof Line(
                                    var stack, var ignored
                            ) -> {
                                g();
                            }
                            case Block b when first instanceof Line(
                                    var stack, var ignored
                            ) -> g();
                            case T t when first instanceof Of(var x) -> g();
                            case Entity aVeryLongName
                                    when ready && first instanceof Line(
                                            var stack, var ignored
                                    ) -> g();
                            default -> {
                            }
                        }
                    }
                }
                """;
        narrow.assertFormats("""
                class A {
                    void f(Object o) {
                        switch (o) {
                            case Item i
                                    when ready
                                            && first instanceof Line(var stack, var ignored) -> {
                                g();
                            }
                            case Block b when first instanceof Line(var stack, var ignored) -> g();
                            case T t
                                    when first instanceof Of(var x) -> g();
                            case Entity aVeryLongName when ready && first instanceof Line(var stack, var ignored) -> g();
                            default -> {
                            }
                        }
                    }
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void whatFollowsTheBlockOfACaseLinesUpWithItsBrace() {
        String out = """
                class A {
                    void f(int n) {
                        switch (n) {
                            case 1: {
                                g();
                            }
                            break;
                            case 2: {
                                g();
                            }
                            // why
                            if (n > 1) {
                                h();
                            }
                            break;
                            case 3:
                                g();
                                {
                                    h();
                                }
                                break;
                            case 4: // note
                            {
                                h();
                            }
                            break;
                            default:
                                g();
                        }
                    }
                }
                """;
        formats("""
                class A {
                    void f(int n) {
                        switch (n) {
                            case 1: {
                                g();
                            }
                                break;
                            case 2:
                                {
                                    g();
                                }
                                // why
                                if (n > 1) {
                                    h();
                                }
                                break;
                            case 3:
                                g();
                                {
                                    h();
                                }
                                break;
                            case 4: // note
                                {
                                    h();
                                }
                                break;
                            default:
                                g();
                        }
                    }
                }
                """, out);
        formats(out, out);
    }

    @Test
    void aSwitchFollowsItsIf() {
        String out = """
                class A {
                    void f(int n, boolean b) {
                        if (b) switch (n) {
                            case 1 -> {
                                g();
                            }
                            default -> h();
                        }
                        else switch (n) {
                            case 2:
                                h();
                            default:
                                g();
                        }
                        for (int i : all) switch (i) {
                            default -> h();
                        }
                        if (b) // why
                            switch (n) {
                                default -> h();
                            }
                        if (aLongConditionThatIsNamedSo(n) && anotherLongConditionThatIsNamedSo(n) && yetAnotherOne(n, b, all))
                            switch (n) {
                                default -> h();
                            }
                    }
                }
                """;
        formats("""
                class A {
                    void f(int n, boolean b) {
                        if (b)
                            switch (n) {
                                case 1 -> {
                                    g();
                                }
                                default -> h();
                            }
                        else
                            switch (n) {
                                case 2:
                                    h();
                                default:
                                    g();
                            }
                        for (int i : all) switch (i) {
                            default -> h();
                        }
                        if (b) // why
                            switch (n) {
                                default -> h();
                            }
                        if (aLongConditionThatIsNamedSo(n) && anotherLongConditionThatIsNamedSo(n) && yetAnotherOne(n, b, all)) switch (n) {
                            default -> h();
                        }
                    }
                }
                """, out);
        formats(out, out);
    }

    @Test
    void aShortLastArgumentIsNotLeftOver() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 60}}");
        String out = """
                class A {
                    void f() {
                        return add(new Step(
                                step(name), Phase.SETUP, null, action
                        ));
                    }
                }
                """;
        narrow.assertFormats("""
                class A {
                    void f() {
                        return add(new Step(step(name), Phase.SETUP, null, action));
                    }
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void argumentsStartALineWhereTheyFitBetter() {
        RuleTester narrow = jpm("{\"java\": {\"lineWidth\": 60}}");
        String out = """
                class A {
                    void f() {
                        var player = Requirement.of("unused player",
                                Effect.async(() -> server.getPlayer(name()))
                                        .flatMap(this::account));
                        use(
                                isEmpty && isPresent
                                        ? permissions(provider)
                                        : first.getProvider(),
                                service, provider
                        );
                        var m = Map.of("offset", first.withOffset(0, 1),
                                "permission", first.withPermission("x"),
                                "style", first.withStyle(shadowed));
                    }
                }
                """;
        narrow.assertFormats("""
                class A {
                    void f() {
                        var player = Requirement.of("unused player", Effect.async(() -> server.getPlayer(name()))
                                .flatMap(this::account));
                        use(isEmpty && isPresent ? permissions(provider) : first.getProvider(), service, provider);
                        var m = Map.of("offset", first.withOffset(0, 1), "permission", first.withPermission("x"), "style", first.withStyle(shadowed));
                    }
                }
                """, out);
        narrow.assertFormats(out, out);
    }

    @Test
    void typeArgumentsOfAMethodReferenceHaveNoSpaceAfterThem() {
        formats(
                """
                        class A {
                            Object o = List::<String> copyOf;
                        }
                        """,
                """
                        class A {
                            Object o = List::<String>copyOf;
                        }
                        """
        );
    }

    @Test
    void aGuardThatFitsStaysAfterItsLabel() {
        formats(
                """
                        class A {
                            void f(Object o) {
                                switch (o) {
                                    case String s
                                            when s.isEmpty() -> g();
                                    case String s
                                            when (s.length() > 1) -> {
                                        g();
                                    }
                                    case String s when s.length() > 1000 && s.startsWith("something long")
                                            && !s.endsWith("something else that is long") -> g();
                                    case String s
                                            when s.length() > 1
                                                    && !s.isBlank() -> g();
                                    default -> when(o);
                                }
                            }
                        }
                        """,
                """
                        class A {
                            void f(Object o) {
                                switch (o) {
                                    case String s when s.isEmpty() -> g();
                                    case String s when (s.length() > 1) -> {
                                        g();
                                    }
                                    case String s when s.length() > 1000 && s.startsWith("something long")
                                            && !s.endsWith("something else that is long") -> g();
                                    case String s when s.length() > 1
                                            && !s.isBlank() -> g();
                                    default -> when(o);
                                }
                            }
                        }
                        """
        );
    }

    @Test
    void lineBreaksOfStatementsStay() {
        String code = """
                class A {
                    int f(boolean a, boolean b) throws Exception {
                        if (a)
                            return 1;
                        else
                            g();
                        if (a) return 2;
                        for (int i = 0;
                             i < 3;
                             i++) {
                            g();
                        }
                        try (var one = open();
                             var two = open()) {
                            g();
                        }
                        try (
                                var one = open();
                                var two = open()
                        ) {
                            g();
                        }
                        String s = a
                                ? "a"
                                : "b";
                        String t = a ? "a"
                                : b ? "b"
                                : "c";
                        return a
                                && b ? 1 : 2;
                    }
                }
                """;
        formats(code, code);
    }

    @Test
    void anElseAfterABodyWithoutBracesIsIndentedAsItsIf() {
        String code = """
                class A {
                    void f(boolean a) {
                        if (a)
                            while (a) {
                                g();
                            }
                        else {
                            h();
                        }
                    }
                }
                """;
        formats(code, code);
    }

    @Test
    void theTypesOfACatchLineUp() {
        formats(
                """
                        class A {
                            void f() {
                                try {
                                    g();
                                } catch (final IllegalArgumentException | IllegalStateException | UnsupportedOperationException | ArithmeticException e) {
                                } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException | ClassCastException eee) {
                                }
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                try {
                                    g();
                                } catch (final IllegalArgumentException | IllegalStateException | UnsupportedOperationException |
                                               ArithmeticException e) {
                                } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException |
                                         ClassCastException eee) {
                                }
                            }
                        }
                        """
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

    @Test
    void whatFollowsABreakThatDidNotFitFlowsOn() {
        formats(
                """
                        class A {
                            boolean f(X x) {
                                return switch (x) {
                                    case ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL, BEACON, BEE_NEST, BEEHIVE, BELL, CAKE, CARTOGRAPHY_TABLE, CAULDRON,
                                         WATER_CAULDRON, LAVA_CAULDRON, CAVE_VINES -> true;
                                    default -> false;
                                };
                            }

                            void rollback(
                                    final String subject, final BlockLogController controller, final Recording recording, final Rollback rollback,
                                    final Requirement<Location> hidden
                            ) {
                            }
                        }
                        """,
                """
                        class A {
                            boolean f(X x) {
                                return switch (x) {
                                    case ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL, BEACON, BEE_NEST, BEEHIVE, BELL, CAKE, CARTOGRAPHY_TABLE,
                                            CAULDRON, WATER_CAULDRON, LAVA_CAULDRON, CAVE_VINES -> true;
                                    default -> false;
                                };
                            }

                            void rollback(
                                    final String subject, final BlockLogController controller, final Recording recording,
                                    final Rollback rollback, final Requirement<Location> hidden
                            ) {
                            }
                        }
                        """
        );
    }

    @Test
    void aCallAfterArgumentsOnLinesOfTheirOwnStaysAfterTheirParenthesis() {
        String code = """
                class A {
                    void f() {
                        final var results = Effect.all(
                                transaction.on(first), transaction.on(second),
                                transaction.on(first), transaction.on(second),
                                transaction.on(first), transaction.on(second)
                        ).await(Duration.ofSeconds(10));
                        getComponentLogger().debug(
                                "Added SuperPerms as backup permission provider and the spawn protection of the server (Lowest)"
                        );
                    }
                }
                """;
        formats(code, code);
    }

    @Test
    void anOperatorStaysAfterAParenthesisThatStartsItsLine() {
        String code = """
                class A {
                    boolean f(Object o) {
                        return o instanceof VaultUnlockedAccountWithALongName(
                                final var wrapped, final var other, final var controller, final var anotherOne, final var last
                        ) && wrapped == economy;
                    }
                }
                """;
        formats(code, code);
    }

    @Test
    void stringsAreNeverSplit() {
        String text = "some words of text ".repeat(9);
        String code = """
                class A {
                    void f() {
                        g("%s",
                                1);
                        h("%s"
                                + "a player");
                    }
                }
                """.formatted(text, text);
        formats(code, code);
    }

    @Test
    void aCallWithALambdaMovesDownAsAWholeIfItsLineIsTooLong() {
        formats(
                """
                        class A {
                            void f() {
                                registerResolver("account_%s_currency_%s_formatted", PlaceholderResolver.throwing((provider, player, matcher) -> {
                                    return provider.format(matcher.group(1));
                                }, IllegalArgumentException.class));
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                registerResolver("account_%s_currency_%s_formatted",
                                        PlaceholderResolver.throwing((provider, player, matcher) -> {
                                            return provider.format(matcher.group(1));
                                        }, IllegalArgumentException.class));
                            }
                        }
                        """
        );
    }

    @Test
    void parametersThatFitOnALineKeepTheirLineBreaks() {
        String code = """
                record Block(
                        Instant time, Actor actor, LogAction action, Location location, boolean rolledBack,
                        BlockData block
                ) {
                }
                """;
        formats(code, code);
    }

    @Test
    void nothingFollowsAnArgumentThatEndsInAPartOfIt() {
        formats(
                """
                        class A {
                            Object f() {
                                return data(group, group.getFeature(Inheritance.class).map(Inheritance::getParents).orElseGet(() -> Effect.succeed(Set.of())), one, two);
                            }

                            Object g() {
                                return add(plan(Economy.class, registration, () -> new EconomyServiceWrapper(controller,
                                        new OtherServiceWrapper(hook, provider), provider), hook));
                            }
                        }
                        """,
                """
                        class A {
                            Object f() {
                                return data(group,
                                        group.getFeature(Inheritance.class)
                                                .map(Inheritance::getParents)
                                                .orElseGet(() -> Effect.succeed(Set.of())),
                                        one, two);
                            }

                            Object g() {
                                return add(plan(Economy.class, registration, () -> new EconomyServiceWrapper(controller,
                                                new OtherServiceWrapper(hook, provider), provider),
                                        hook));
                            }
                        }
                        """
        );
    }

    @Test
    void aCallAfterOneWithArgumentsStartsALineIfItFitsThere() {
        formats(
                """
                        class A {
                            Object f() {
                                return Effect.fromFuture(() -> chat().getPrefixAsync(context, subject)).map(prefix -> present(prefix.orElse(null)));
                            }

                            Object g() {
                                return Services.find(RegionManagerService.class).orElseThrow(() ->
                                        new IllegalStateException("SuperiorSkyblock2 is not enabled"));
                            }
                        }
                        """,
                """
                        class A {
                            Object f() {
                                return Effect.fromFuture(() -> chat().getPrefixAsync(context, subject))
                                        .map(prefix -> present(prefix.orElse(null)));
                            }

                            Object g() {
                                return Services.find(RegionManagerService.class).orElseThrow(() ->
                                        new IllegalStateException("SuperiorSkyblock2 is not enabled"));
                            }
                        }
                        """
        );
    }

    @Test
    void theKeysOfAMapStayWithValuesThatDoNotFit() {
        formats(
                """
                        class A {
                            Object a = Fakes.fake(User.class, "permanent user of a group", Map.of("in", arguments -> user.in((World) arguments[0]),
                                    "getWorld", arguments -> Optional.empty()));
                            Object b = Map.of(
                                    "getServer", arguments -> server,
                                    "getPluginManager", arguments -> fake(PluginManager.class, "plugins of the server", Map.of("registerEvents", no -> null)));
                        }
                        """,
                """
                        class A {
                            Object a = Fakes.fake(User.class, "permanent user of a group", Map.of(
                                    "in", arguments -> user.in((World) arguments[0]),
                                    "getWorld", arguments -> Optional.empty()
                            ));
                            Object b = Map.of(
                                    "getServer", arguments -> server,
                                    "getPluginManager", arguments -> fake(
                                            PluginManager.class, "plugins of the server", Map.of("registerEvents", no -> null)
                                    )
                            );
                        }
                        """
        );
    }

    @Test
    void aLambdaFollowsAnArgumentThatMovedToTheNextLine() {
        formats(
                """
                        class A {
                            void f() {
                                planned.add(plan(net.milkbowl.vault2.chat.Chat.class, "vault to vault unlocked chats, prefixes", registration, name,
                                        () -> new VaultUnlockedChatServiceWrapper(permissions(provider, Permission.class), service.get(), provider)));
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                planned.add(plan(net.milkbowl.vault2.chat.Chat.class, "vault to vault unlocked chats, prefixes", registration,
                                        name, () -> new VaultUnlockedChatServiceWrapper(
                                                permissions(provider, Permission.class), service.get(), provider
                                        )));
                            }
                        }
                        """
        );
    }

    @Test
    void aSwitchStaysAfterAnOperatorIfItsFirstLineFits() {
        String code = """
                class A {
                    boolean f() {
                        return lines.stream().allMatch(TextLine.class::isInstance) || lines.size() == 1 && switch (lines.getFirst()) {
                            case PagedLine paged -> paged.isText();
                            default -> true;
                        };
                    }

                    boolean g() {
                        return player != null && switch (flag) {
                            case button -> true;
                            default -> false;
                        };
                    }
                }
                """;
        formats(code, code);
        formats(
                """
                        class A {
                            boolean f() {
                                return lines.stream().allMatch(AnotherLineWithALongName.class::isInstance) || lines.size() == 1 && switch (lines.getFirst()) {
                                    default -> true;
                                };
                            }
                        }
                        """,
                """
                        class A {
                            boolean f() {
                                return lines.stream().allMatch(AnotherLineWithALongName.class::isInstance)
                                        || lines.size() == 1 && switch (lines.getFirst()) {
                                            default -> true;
                                        };
                            }
                        }
                        """
        );
    }

    @Test
    void theInterfacesOfARecordFillTheLineAfterItsParenthesis() {
        formats(
                """
                        record ZNpcCharacter(NpcEntry entry)
                                implements Character, Persistence, ViewPermission, ViewDistance, Skinnable,
                                Equipment, Glowing, LookAtPlayers, Scale {
                        }

                        record DecentHologram(
                                eu.decentsoftware.holograms.api.holograms.Hologram hologram) implements Hologram, Persistence, Viewers, ViewPermission, Pages, Clickable, ClickActions {
                        }

                        record NpcPluginCharacters(NPC npc, UUID id) implements Characters, Persistence, Viewers, Skinnable, Equipment, Glowing, LookAtPlayers, Collision, TabList, ScaleOfTheNpc {
                        }
                        """,
                """
                        record ZNpcCharacter(NpcEntry entry)
                                implements Character, Persistence, ViewPermission, ViewDistance, Skinnable,
                                Equipment, Glowing, LookAtPlayers, Scale {
                        }

                        record DecentHologram(
                                eu.decentsoftware.holograms.api.holograms.Hologram hologram
                        ) implements Hologram, Persistence, Viewers, ViewPermission, Pages, Clickable, ClickActions {
                        }

                        record NpcPluginCharacters(
                                NPC npc, UUID id
                        ) implements Characters, Persistence, Viewers, Skinnable, Equipment, Glowing, LookAtPlayers, Collision, TabList,
                                ScaleOfTheNpc {
                        }
                        """
        );
    }

    @Test
    void argumentsThatFitTogetherOnTheNextLineAreNotSplit() {
        formats(
                """
                        class A {
                            void f() {
                                hookService(plugin, ProtectionController.class, () -> new LandClaimPluginController(plugin), ServicePriority.Normal);
                                Expect.that(entries.size() <= query.limit(), entries.size() + " entries are more than the limit of this big query");
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                hookService(
                                        plugin, ProtectionController.class, () -> new LandClaimPluginController(plugin), ServicePriority.Normal
                                );
                                Expect.that(
                                        entries.size() <= query.limit(), entries.size() + " entries are more than the limit of this big query"
                                );
                            }
                        }
                        """
        );
    }

    @Test
    void whatFollowsAFirstArgumentOnSeveralLinesStartsInItsColumn() {
        formats(
                """
                        class A {
                            Object f() {
                                return transactions(Scenario.builder(subject, "bank lifecycle")
                                        .mutating()
                                        .requires(player),
                                        BANK);
                            }

                            void g() {
                                Expect.that(banks.stream().anyMatch(bank -> bank.getId().equals(scope.get(BANK).getId()) && bank.isOpenToEveryone()),
                                        "getBanks(player) does not contain the new bank");
                            }
                        }
                        """,
                """
                        class A {
                            Object f() {
                                return transactions(
                                        Scenario.builder(subject, "bank lifecycle")
                                                .mutating()
                                                .requires(player),
                                        BANK
                                );
                            }

                            void g() {
                                Expect.that(
                                        banks.stream()
                                                .anyMatch(bank -> bank.getId().equals(scope.get(BANK).getId()) && bank.isOpenToEveryone()),
                                        "getBanks(player) does not contain the new bank"
                                );
                            }
                        }
                        """
        );
    }

    @Test
    void aLambdaStaysWholeIfItsCallFitsOnALineOfItsOwn() {
        formats(
                """
                        class A {
                            boolean f() {
                                return holder.data().toCollection().stream().anyMatch(node -> node.getContexts().equals(context) && filter.test(node));
                            }
                        }
                        """,
                """
                        class A {
                            boolean f() {
                                return holder.data().toCollection().stream()
                                        .anyMatch(node -> node.getContexts().equals(context) && filter.test(node));
                            }
                        }
                        """
        );
    }

    @Test
    void streamStaysWithWhatItStreams() {
        formats(
                """
                        class A {
                            Object f() {
                                return manager().getHolograms().stream().filter(HologramLibController::isSupported).map(HologramLibHologram::new).toList();
                            }

                            Object g() {
                                return page.getActions(decent(type), firstOfAll).stream().filter(action -> isSupported(action)).flatMap(action -> read(action).stream());
                            }
                        }
                        """,
                """
                        class A {
                            Object f() {
                                return manager().getHolograms().stream()
                                        .filter(HologramLibController::isSupported)
                                        .map(HologramLibHologram::new)
                                        .toList();
                            }

                            Object g() {
                                return page.getActions(decent(type), firstOfAll).stream()
                                        .filter(action -> isSupported(action))
                                        .flatMap(action -> read(action).stream());
                            }
                        }
                        """
        );
    }

    @Test
    void whatFollowsAParenthesisOnItsOwnLineStaysThereIfAllOfItFits() {
        String code = """
                class A {
                    void f() {
                        throw new WorldOperationException(
                                WorldOperationException.Reason.WORLD_NOT_FOUND
                        ).key(world.key()).path(source);
                    }

                    Object g() {
                        return Commands.argument("options", new CommandOptionsArgument(Map.of(
                                "full", BoolArgumentType.bool(),
                                "key", new KeyArgument()
                        ))).executes(this);
                    }
                }
                """;
        formats(code, code);
        formats(
                """
                        class A {
                            void f() {
                                CompletableFuture.allOf(world.getPlayers().stream()
                                        .map(player -> player.teleportAsync(fallbackSpawn, COMMAND))
                                        .toArray(CompletableFuture[]::new)
                                ).thenCompose(ignored -> plugin.unload(world, true)).thenAccept(success -> {
                                    done(success);
                                });
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                CompletableFuture.allOf(world.getPlayers().stream()
                                                .map(player -> player.teleportAsync(fallbackSpawn, COMMAND))
                                                .toArray(CompletableFuture[]::new))
                                        .thenCompose(ignored -> plugin.unload(world, true))
                                        .thenAccept(success -> {
                                            done(success);
                                        });
                            }
                        }
                        """
        );
    }

    @Test
    void aTryOrLoopWithABlockStaysOnTheLineOfItsIf() {
        String code = """
                class A {
                    void f() {
                        if (Files.isRegularFile(path)) try (final var input = NBTInputStream.create(path)) {
                            input.readTag().forEach(root::put);
                        }
                        if (legacyName != null) try {
                            migrate();
                        } catch (final IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        if (provider != null) for (final var entry : resolvers.entrySet()) {
                            resolve(entry);
                        }
                        if (provider != null)
                            for (final var entry : resolvers.entrySet()) {
                                resolve(entry);
                            }
                    }
                }
                """;
        formats(code, code);
    }

    @Test
    void theLastCallOfAChainMovesAsAWholeIfItFitsOnALineOfItsOwn() {
        formats(
                """
                        class A {
                            void f() {
                                plugin.getWorldRegistry().registerIfAbsent(build.key(), build.getDimension(), true, build.getGenerator().orElse(null));
                            }
                        }
                        """,
                """
                        class A {
                            void f() {
                                plugin.getWorldRegistry()
                                        .registerIfAbsent(build.key(), build.getDimension(), true, build.getGenerator().orElse(null));
                            }
                        }
                        """
        );
    }

    @Test
    void aLongChainOfConditionalsHasALineForEach() {
        formats(
                """
                        class A {
                            long time = years >= 1 ? years : months >= 1 ? months : weeks >= 1 ? weeks : days >= 1 ? days : hours >= 1 ? hours : minutes;
                        }
                        """,
                """
                        class A {
                            long time = years >= 1
                                    ? years
                                    : months >= 1 ? months
                                    : weeks >= 1 ? weeks
                                    : days >= 1 ? days
                                    : hours >= 1 ? hours
                                    : minutes;
                        }
                        """
        );
    }

    @Test
    void lineBreaksInsideArgumentsStay() {
        String code = """
                class A {
                    void f() {
                        handle(plugin, sender, new WorldOperationException(
                                WorldOperationException.Reason.EVENT_CANCELLED
                        ));
                    }
                }
                """;
        formats(code, code);
    }
}
