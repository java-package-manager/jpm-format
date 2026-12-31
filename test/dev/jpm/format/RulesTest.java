package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.RuleTester;
import dev.jpm.format.api.Severity;
import dev.jpm.format.rules.BareJavadocUrl;
import dev.jpm.format.rules.DeprecatedWithoutJavadoc;
import dev.jpm.format.rules.EmptyCatchBlock;
import dev.jpm.format.rules.EqualsAndHashcode;
import dev.jpm.format.rules.FullyQualifiedNameCanBeImported;
import dev.jpm.format.rules.ImportOrder;
import dev.jpm.format.rules.JavaFormat;
import dev.jpm.format.rules.LicenseHeader;
import dev.jpm.format.rules.LocalCanBeFinal;
import dev.jpm.format.rules.MissingOverrideAnnotation;
import dev.jpm.format.rules.NonJavadocComment;
import dev.jpm.format.rules.OnDemandImport;
import dev.jpm.format.rules.PointlessBooleanExpression;
import dev.jpm.format.rules.RedundantSuppression;
import dev.jpm.format.rules.SameReturnValue;
import dev.jpm.format.rules.SequencedCollectionMethodCanBeUsed;
import dev.jpm.format.rules.StringEquality;
import dev.jpm.format.rules.UnnecessaryFullyQualifiedName;
import dev.jpm.format.rules.UnnecessaryModifier;
import dev.jpm.format.rules.UnusedImport;
import dev.jpm.format.rules.UnusedLocalVariable;
import dev.jpm.format.rules.UnusedPrivateMember;
import org.junit.jupiter.api.Test;

import java.time.Year;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RulesTest {
    @Test
    void javaFormatLaysOutCode() {
        RuleTester.withBuiltins().assertFormats("class A{int x;void f(){if(x>0){x--;}}}", """
                class A {
                    int x;

                    void f() {
                        if (x > 0) {
                            x--;
                        }
                    }
                }
                """);
    }

    @Test
    void javaFormatWithTabsKeepsTextBlocks() {
        String out = RuleTester.of(new JavaFormat())
                .config("{\"java\": {\"useTabs\": true}}")
                .format("class A { String s = \"\"\"\n    keep\n    \"\"\"; void f() { int y = 1; } }");
        assertTrue(out.contains("\n\tvoid f() {\n\t\tint y = 1;"), out);
        assertTrue(out.contains("\n            keep\n            \"\"\";"), out);
    }

    @Test
    void javaFormatWithTwoSpaceIndent() {
        String out = RuleTester.of(new JavaFormat())
                .config("{\"java\": {\"lineWidth\": 100, \"indentWidth\": 2}}")
                .format("class A { void f() { } }");
        assertEquals("class A {\n  void f() {}\n}\n", out);
    }

    @Test
    void palantirStyleIsPalantirsOutputAsItIs() {
        String in = "class A {\n    void f() {}\n\n\n    int x;\n}\n";
        var before = ExternalFormatter.stub;
        List<String> asked = new ArrayList<>();
        ExternalFormatter.stub = (spec, source) -> {
            asked.add(spec.name() + "@" + spec.version());
            return source.replace("\n\n\n", "\n\n");
        };
        try {
            String out = RuleTester.withBuiltins()
                    .config("{\"java\": {\"style\": \"palantir\"}}")
                    .format(in);
            assertEquals(
                    "class A {\n    void f() {}\n\n    int x;\n}\n",
                    out, "no rule of the jpm style runs after it"
            );
            assertEquals("palantir@2.103.0", asked.getFirst());
        } finally {
            ExternalFormatter.stub = before;
        }
    }

    @Test
    void javaFormatWithAnyWidthAndIndent() {
        String in = "class A { void f() { if (true) { call(aaaaaaaaaa, bbbbbbbbbb, cccccccccc, dddddddddd); } } }";
        RuleTester own = RuleTester.of(new JavaFormat()).config("{\"java\": {\"lineWidth\": 50, \"indentWidth\": 3}}");
        own.assertFormats(in, """
                class A {
                   void f() {
                      if (true) {
                         call(aaaaaaaaaa, bbbbbbbbbb, cccccccccc,
                               dddddddddd);
                      }
                   }
                }
                """);
    }

    @Test
    void importOrderByGroups() {
        RuleTester.of(new ImportOrder()).assertFormats(
                """
                        package p;

                        import static org.junit.Assert.assertTrue;
                        import javax.swing.JFrame;
                        import java.util.List;
                        import com.google.Foo;
                        import java.util.ArrayList;
                        import org.Bar;
                        import static java.util.Objects.requireNonNull;
                        import com.google.Foo;

                        class A {}
                        """,
                """
                        package p;

                        import com.google.Foo;
                        import org.Bar;

                        import javax.swing.JFrame;
                        import java.util.ArrayList;
                        import java.util.List;

                        import static java.util.Objects.requireNonNull;
                        import static org.junit.Assert.assertTrue;

                        class A {}
                        """
        );
    }

    @Test
    void importOrderCustomGroupsAndWildcards() {
        RuleTester t = RuleTester.of(new ImportOrder()).config("""
                { "imports": { "groups": ["java.*", "*"], "wildcardThreshold": 2 } } // static goes last by default
                """);
        assertEquals("""
                import java.util.*;

                import a.B;
                import static x.Y.z;
                class A {}
                """, t.format("import a.B;\nimport java.util.Map;\nimport static x.Y.z;\nimport java.util.List;\nclass "
                + "A " + "{}\n"));
    }

    @Test
    void importOrderKeepsTheOrderOfAGroupsPatterns() {
        RuleTester t = RuleTester.of(new ImportOrder()).config("""
                { "imports": { "groups": [["org.*", "com.*"], "*"] } }
                """);
        assertEquals(
                "import org.b.B;\nimport org.c.C;\nimport com.a.A;\n\nimport x.X;\nclass A {}\n",
                t.format("import com.a.A;\nimport x.X;\nimport org.c.C;\nimport org.b.B;\nclass A {}\n")
        );
    }

    @Test
    void importOrderLeavesCommentedImportsAlone() {
        String in = "import b.B;\n// keep me\nimport a.A;\nclass C {}\n";
        assertEquals(in, RuleTester.of(new ImportOrder()).format(in));
    }

    @Test
    void unusedImportsAreRemoved() {
        RuleTester t = RuleTester.of(new UnusedImport());
        String in = """
                package p;

                import java.util.List;
                import java.util.Map;
                import java.lang.String;
                import p.Same;
                import java.util.Set;
                import java.util.Set;
                import java.io.*;
                import static java.util.Objects.requireNonNull;
                import static java.util.Objects.hash;

                /** See {@link Map}. */
                class A { Set<String> s; Object o = requireNonNull(null); }
                """;
        t.assertFormats(in, """
                package p;

                import java.util.Map;
                import java.util.Set;
                import java.io.*;
                import static java.util.Objects.requireNonNull;

                /** See {@link Map}. */
                class A { Set<String> s; Object o = requireNonNull(null); }
                """);
        assertEquals(
                List.of(
                        "3:1 style/UnusedImport Unused import 'java.util.List'",
                        "5:1 style/UnusedImport Redundant import 'java.lang.String': java.lang is imported implicitly",
                        "6:1 style/UnusedImport Redundant import 'p.Same': same package",
                        "8:1 style/UnusedImport Duplicate import 'java.util.Set'",
                        "11:1 style/UnusedImport Unused import 'static java.util.Objects.hash'"
                ),
                t.findings(in)
        );
    }

    @Test
    void importsReferredToInJavadocAreKept() {
        String in = """
                import java.io.File;
                import java.nio.file.Path;
                import java.util.Collection;
                import java.util.List;
                import java.util.Map;
                import java.util.Set;

                /**
                 * {@link #m(Map, int[])} and {@link String#join(CharSequence, Set...)}.
                 */
                class A {
                    /// Reads a [File], like [java.nio.file.Files#readString(Path)] and [the list][Collection].
                    void m() {}
                }
                """;
        RuleTester.of(new UnusedImport()).assertFormats(in, in.replace("import java.util.List;\n", ""));
    }

    @Test
    void unnecessaryModifiersAreRemoved() {
        RuleTester.of(new UnnecessaryModifier()).assertFormats(
                """
                        interface I {
                            public abstract void f();
                            public static final int X = 1;
                            public default void g() {}
                            public static class N {}
                        }
                        class C {
                            static interface J {}
                            static enum E { A; private E() {} }
                            final record R() {}
                            static class Keep {}
                        }
                        """,
                """
                        interface I {
                            void f();
                            int X = 1;
                            default void g() {}
                            class N {}
                        }
                        class C {
                            interface J {}
                            enum E { A; E() {} }
                            record R() {}
                            static class Keep {}
                        }
                        """
        );
    }

    @Test
    void licenseHeaderIsAddedAndKeepsItsYear() {
        RuleTester t = RuleTester.of(new LicenseHeader()).config("{\"java\": {\"licenseHeader\": \"(c) $YEAR Acme\"}}");
        int year = Year.now().getValue();
        t.assertFormats(
                "// old header\npackage p;\nclass A {}\n",
                "/* (c) " + year + " Acme */\n\npackage p;\nclass A {}\n"
        );
        t.assertFormats(
                "/* (c) 2019-2021 Acme */\n\npackage p;\nclass A {}\n",
                "/* (c) 2019-2021 Acme */\n\npackage p;\nclass A {}\n"
        );
        t.assertFormats("/** Docs. */\nclass A {}\n", "/* (c) " + year + " Acme */\n\n/** Docs. */\nclass A {}\n");
    }

    @Test
    void licenseHeadersThatDoNotFitGetTheirOwnLines() {
        String code = "package p;\n\nclass A {\n}\n";
        String fits = "a".repeat(34);
        RuleTester t = RuleTester.withBuiltins()
                .config("{\"java\": {\"lineWidth\": 40, \"licenseHeader\": \"" + fits + "\"}}");
        t.assertFormats(code, "/* " + fits + " */\n\n" + code);
        t = RuleTester.withBuiltins().config("{\"java\": {\"lineWidth\": 40, \"licenseHeader\": \"" + fits + "b\"}}");
        t.assertFormats(code, "/*\n" + fits + "b\n*/\n\n" + code);
        t = RuleTester.withBuiltins().config("{\"java\": {\"lineWidth\": 40, \"licenseHeader\":"
                + " \"Copyright (c) $YEAR Acme and all of its many contributors\\n\\n  MIT\"}}");
        String want = "/*\nCopyright (c) 2019 Acme and all of its\nmany contributors\n\n  MIT\n*/\n\n";
        t.assertFormats(want + code, want + code);
        t.assertFormats(
                "/*\n * Copyright (c) 2019 Acme and all\n * of its many contributors\n *\n * MIT\n */\n" + code,
                want + code
        );
        t.assertFormats("// Copyright (c) 2019 Acme and all of its many contributors\n// MIT\n" + code, want + code);
    }

    @Test
    void aLicenseHeaderInAnotherFormIsReplacedNotRepeated() {
        RuleTester t = RuleTester.of(new LicenseHeader()).config("{\"java\": {\"licenseHeader\": \"(c) $YEAR Acme\"}}");
        t.assertFormats("/*\n * (c) 2019 Acme\n */\nclass A {}\n", "/* (c) 2019 Acme */\n\nclass A {}\n");
        t.assertFormats("/* (c) 2019 Acme */\nclass A {}\n", "/* (c) 2019 Acme */\nclass A {}\n");
    }

    @Test
    void theLicenseHeaderIsNoCommentToRemove() {
        RuleTester t = RuleTester.of(new NonJavadocComment()).config("{\"java\": {\"licenseHeader\": \"Acme\"},"
                + " \"linter\": {\"rules\": {\"style\": {\"NonJavadocComment\": \"warn\"}}}}");
        assertEquals(
                List.of("4:1 style/NonJavadocComment Comment that is not Javadoc"),
                t.findings("/* Acme */\n\npackage p;\n// no\n")
        );
    }

    @Test
    void licenseHeaderIsWrittenWithoutCommentMarks() {
        for (String bad : List.of("/* Acme */", "// Acme", "a */ b", " ")) {
            FormatException e = assertThrows(FormatException.class, () -> RuleTester.of(new LicenseHeader())
                    .config("{\"java\": {\"licenseHeader\": \"" + bad + "\"}}")
                    .format("class A {}"));
            assertTrue(e.getMessage().startsWith("java.licenseHeader is"), e.getMessage());
        }
    }

    @Test
    void pointlessBooleanExpressions() {
        RuleTester t = RuleTester.of(new PointlessBooleanExpression());
        assertEquals(
                List.of(
                        "1:35 complexity/PointlessBooleanExpression 'b == true' can be simplified to 'b'",
                        "1:53 complexity/PointlessBooleanExpression 'false != b' can be simplified to 'b'",
                        "1:72 complexity/PointlessBooleanExpression 'f() == false' can be simplified to '!f()'",
                        "1:93 complexity/PointlessBooleanExpression 'b && true' can be simplified to 'b'"
                ),
                t.findings(
                        "class A { boolean b; void g(){if (b == true) {} if (false != b) {} if (f() == false) {} if (b "
                                + "&& true) {} if (b && false) {} } boolean f(){return b;} }"
                )
        );
        var fix = t.check("class A { boolean b = (1 > 2) != true; }").getFirst().fix();
        assertEquals("class A { boolean b = !(1 > 2); }", fix.apply("class A { boolean b = (1 > 2) != true; }"));
    }

    @Test
    void nonJavadocComments() {
        String source = """
                /** Kept. */
                class A {
                    // gone with its line
                    int a = 1; // gone with the space before it
                    String s = "// not a comment" + '/' + \"""
                        /* not one either */
                        \""";
                    /* gone */
                    void f() {} // jpm-ignore lint/style/NonJavadocComment: kept
                    //noinspection unused
                    int b;
                }
                """;
        assertTrue(RuleTester.of(new NonJavadocComment())
                .check(source)
                .stream()
                .noneMatch(f -> f.rule().equals("NonJavadocComment")));
        RuleTester t = RuleTester.of(new NonJavadocComment())
                .config("{\"linter\": {\"rules\": {\"style\": {\"NonJavadocComment\": \"error\"}}}}");
        List<Finding> found = t.check(source)
                .stream()
                .filter(f -> f.rule().equals("NonJavadocComment"))
                .toList();
        assertEquals(
                List.of(
                        "3:5 style/NonJavadocComment Comment that is not Javadoc",
                        "4:16 style/NonJavadocComment Comment that is not Javadoc",
                        "8:5 style/NonJavadocComment Comment that is not Javadoc"
                ),
                found.stream().map(Finding::brief).toList()
        );
        List<Fix.Edit> edits = found.stream().flatMap(f -> f.fix().edits().stream()).toList();
        assertEquals("""
                /** Kept. */
                class A {
                    int a = 1;
                    String s = "// not a comment" + '/' + \"""
                        /* not one either */
                        \""";
                    void f() {} // jpm-ignore lint/style/NonJavadocComment: kept
                    //noinspection unused
                    int b;
                }
                """, Fix.apply(source, edits));
    }

    @Test
    void bareJavadocUrls() {
        String source = """
                /**
                 * From OSV (https://osv.dev): see https://example.com/a_(b). Or http://x.org/c.
                 * Kept: <a href="https://api.osv.dev">api.osv.dev</a>, <a href="https://a.dev">https://a.dev</a>,
                 * {@code https://b.dev}, {@literal {https://c.dev}}, <code>https://d.dev</code>, https://
                 * <pre>
                 * https://e.dev
                 * </pre>
                 */
                class A {
                    // https://not-javadoc.dev
                    String s = "https://string.dev";
                }
                """;
        RuleTester t = RuleTester.of(new BareJavadocUrl());
        List<Finding> found = t.check(source)
                .stream()
                .filter(f -> f.rule().equals("BareJavadocUrl"))
                .toList();
        assertEquals(
                List.of(
                        "2:14 style/BareJavadocUrl URL in Javadoc that is not a link",
                        "2:36 style/BareJavadocUrl URL in Javadoc that is not a link",
                        "2:66 style/BareJavadocUrl URL in Javadoc that is not a link"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertTrue(found.stream().allMatch(f -> f.severity() == Severity.WARN));
        List<Fix.Edit> edits = found.stream().flatMap(f -> f.fix().edits().stream()).toList();
        assertTrue(Fix.apply(source, edits)
                .contains(
                        " * From OSV (<a href=\"https://osv.dev\">https://osv.dev</a>): see "
                                + "<a href=\"https://example.com/a_(b)\">https://example.com/a_(b)</a>. "
                                + "Or <a href=\"http://x.org/c\">http://x.org/c</a>.\n"
                ));
    }

    @Test
    void sequencedCollectionMethods() {
        String source = """
                import java.util.*;
                class A {
                    List<String> list() { return List.of(); }
                    void f(List<String> a, ArrayList<Integer> b, String[] c, Map<Integer, String> m) {
                        a.get(0); b.get(b.size() - 1); list().get(list().size() - 1); a.get((a.size() - 1));
                        a.get(1); a.get(b.size() - 1); a.get(a.size() - 2); c[0].length(); m.get(0);
                    }
                }
                """;
        RuleTester off = RuleTester.of(new SequencedCollectionMethodCanBeUsed())
                .withTypes()
                .config("{\"linter\": {\"rules\": {\"style\": {\"SequencedCollectionMethodCanBeUsed\": \"off\"}}}}");
        assertTrue(off.findings(source).stream().noneMatch(f -> f.contains("SequencedCollectionMethodCanBeUsed")));
        RuleTester t = RuleTester.of(new SequencedCollectionMethodCanBeUsed()).withTypes();
        List<Finding> found = t.check(source)
                .stream()
                .filter(f -> f.rule().equals("SequencedCollectionMethodCanBeUsed"))
                .toList();
        assertTrue(found.stream().allMatch(f -> f.severity() == Severity.WARN));
        assertEquals(
                List.of(
                        "5:9 style/SequencedCollectionMethodCanBeUsed 'a.get(0)' can be replaced with 'getFirst()'",
                        "5:19 style/SequencedCollectionMethodCanBeUsed 'b.get(b.size() - 1)' can be replaced with "
                                + "'getLast()'",
                        "5:40 style/SequencedCollectionMethodCanBeUsed 'list().get(list().size() - 1)' can be replaced "
                                + "with 'getLast()'",
                        "5:71 style/SequencedCollectionMethodCanBeUsed 'a.get((a.size() - 1))' can be replaced with "
                                + "'getLast()'"
                ),
                found.stream().map(Finding::brief).toList()
        );
        List<Fix.Edit> edits = found.stream().flatMap(f -> f.fix().edits().stream()).toList();
        assertTrue(Fix.apply(source, edits).contains("a.getFirst(); b.getLast(); list().getLast(); a.getLast();\n"));
    }

    @Test
    void sequencedCollectionRemoveAndAddMethods() {
        String source = """
                import java.util.*;
                class A {
                    void f(List<String> a, List<Integer> b, Collection<Integer> c, Deque<String> d) {
                        a.remove(0); b.remove(b.size() - 1); String s = a.remove(a.size() - 1);
                        b.remove(Integer.valueOf(0)); b.remove((Object) 0); c.remove(0); a.remove(1); d.remove();
                        a.add(0, "x"); b.add(b.size(), 1);
                        a.add(1, "x"); a.add(a.size() - 1, "x"); c.add(0); a.add("x");
                    }
                }
                """;
        RuleTester t = RuleTester.of(new SequencedCollectionMethodCanBeUsed()).withTypes();
        List<Finding> found = t.check(source)
                .stream()
                .filter(f -> f.rule().equals("SequencedCollectionMethodCanBeUsed"))
                .toList();
        assertEquals(
                List.of(
                        "4:9 style/SequencedCollectionMethodCanBeUsed 'a.remove(0)' can be replaced with "
                                + "'removeFirst()'",
                        "4:22 style/SequencedCollectionMethodCanBeUsed 'b.remove(b.size() - 1)' can be replaced with "
                                + "'removeLast()'",
                        "4:57 style/SequencedCollectionMethodCanBeUsed 'a.remove(a.size() - 1)' can be replaced with "
                                + "'removeLast()'",
                        "6:9 style/SequencedCollectionMethodCanBeUsed 'a.add(0, \"x\")' can be replaced with "
                                + "'addFirst(\"x\")'",
                        "6:24 style/SequencedCollectionMethodCanBeUsed 'b.add(b.size(), 1)' can be replaced with "
                                + "'addLast(1)'"
                ),
                found.stream().map(Finding::brief).toList()
        );
        List<Fix.Edit> edits = found.stream().flatMap(f -> f.fix().edits().stream()).toList();
        assertTrue(Fix.apply(source, edits).contains("a.removeFirst(); b.removeLast(); String s = a.removeLast();\n"));
        assertTrue(Fix.apply(source, edits).contains("a.addFirst(\"x\"); b.addLast(1);\n"));
    }

    @Test
    void sameReturnValues() {
        String source = """
                class A {
                    boolean same(int x) { if (x > 0) return true; return (true); }
                    int minusOne(int x) { switch (x) { case 1: return -1; default: return -1; } }
                    String none(int x) { if (x > 0) return null; return null; }
                    boolean single() { return true; }
                    boolean differ(int x) { if (x > 0) return true; return false; }
                    long kinds(int x) { if (x > 0) return 1; return 1L; }
                    int signs(int x) { if (x > 0) return 1; return -1; }
                    int computed(int x) { if (x > 0) return x; return x; }
                    Runnable inner(int x) {
                        if (x > 0) return () -> { return; };
                        java.util.function.IntSupplier s = () -> { if (x > 1) return 1; return 1; };
                        return new Runnable() { public void run() {} };
                    }
                    @SuppressWarnings("SameReturnValue")
                    boolean kept(int x) { if (x > 0) return true; return true; }
                    Void visit(int x) { if (x > 0) return null; return null; }
                }
                """;
        RuleTester t = RuleTester.of(new SameReturnValue());
        List<Finding> found = t.check(source)
                .stream()
                .filter(f -> f.rule().equals("SameReturnValue"))
                .toList();
        assertEquals(
                List.of(
                        "2:13 suspicious/SameReturnValue Method 'same' always returns 'true'",
                        "3:9 suspicious/SameReturnValue Method 'minusOne' always returns '-1'",
                        "4:12 suspicious/SameReturnValue Method 'none' always returns 'null'"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertTrue(found.stream().allMatch(f -> f.severity() == Severity.WARN && f.fix() == null));
    }

    @Test
    void emptyCatchBlocks() {
        RuleTester t = RuleTester.of(new EmptyCatchBlock());
        assertEquals(
                List.of("1:29 suspicious/EmptyCatchBlock Empty catch block hides the exception"),
                t.findings("class A { void f() { try {} catch (Exception e) {} "
                        + "try {} catch (Exception ignored) {} try {} catch (Exception e) { /* fine */ } } }")
        );
    }

    @Test
    void unusedLocals() {
        RuleTester t = RuleTester.of(new UnusedLocalVariable());
        assertEquals(
                List.of(
                        "3:13 correctness/UnusedLocalVariable Local variable 'a' is never used",
                        "8:18 correctness/UnusedLocalVariable Local variable 'k' is never used"
                ),
                t.findings("""
                        class A {
                            void f(int p) {
                                int a = 1;
                                int b = 2; Runnable r = () -> System.out.println(b); r.run();
                            }
                            private void g(int used, int q) { System.out.println(used); }
                            void h() {
                                for (int k = 0, n = 3; n > 0; n--) {}
                                int ignored = 0;
                            }
                        }
                        """)
        );
    }

    @Test
    void unusedPrivateMembers() {
        RuleTester t = RuleTester.of(new UnusedPrivateMember());
        assertEquals(
                List.of(
                        "2:17 correctness/UnusedPrivateMember Private field 'dead' is never used",
                        "5:18 correctness/UnusedPrivateMember Private method 'never()' is never used",
                        "8:50 correctness/UnusedPrivateMember Private field 'notUsedStatic' is never used"
                ),
                t.findings("""
                        class A implements java.io.Serializable {
                            private int dead;
                            private int live = 1;
                            private static final long serialVersionUID = 1L;
                            private void never() {}
                            private void used() {}
                            @Deprecated private int annotated;
                            record R(int component) { private static int notUsedStatic; }
                            int get() { used(); return this.live; }
                        }
                        """)
        );
    }

    @Test
    void typeAwareRules() {
        RuleTester t = RuleTester.of(new MissingOverrideAnnotation(), new StringEquality()).withTypes();
        String in = """
                class A implements Comparable<A> {
                    public int compareTo(A o) { return 0; }
                    public String toString() { return ""; }
                    @Override public int hashCode() { return 1; }
                    public void own() {}
                    boolean eq(String a, String b) { return a == b || a != null; }
                }
                """;
        assertEquals(
                List.of(
                        "2:16 style/MissingOverrideAnnotation Method 'compareTo' overrides a supertype method but has "
                                + "no @Override",
                        "3:19 style/MissingOverrideAnnotation Method 'toString' overrides a supertype method but has "
                                + "no @Override",
                        "6:45 correctness/StringEquality String compared with '==' instead of equals()"
                ),
                t.findings(in)
        );
        var fixes = t.check(in);
        assertTrue(fixes.getFirst().fix().apply(in).contains("\n    @Override\n    public int compareTo(A o)"));
        assertTrue(fixes.get(2).fix().apply(in).contains("return a.equals(b) || a != null;"));
    }

    @Test
    void localCanBeFinalReportsWhatIsNeverAssignedAgain() {
        RuleTester t = RuleTester.of(new LocalCanBeFinal())
                .config("{\"linter\": {\"rules\": {\"style\": {\"LocalCanBeFinal\": \"warn\"}}}}");
        String in = """
                import java.util.List;

                class A {
                    int m(int p, int q, final int r, @Deprecated String s) {
                        q++;
                        var x = 1;
                        int y = 2;
                        y += 1;
                        int a = 1, b = 2;
                        int late;
                        late = 3;
                        for (int i = 0, n = 3; i < n; i++) {}
                        for (int k = 0; k < 3; ) { break; }
                        for (String e : List.of("e")) {}
                        try { s.length(); } catch (RuntimeException e) {} catch (Error | Exception e) {}
                        Runnable run = () -> { int inLambda = 1; };
                        switch (p) {
                            case 1:
                                int z = 1;
                                break;
                            default:
                                z = 2;
                        }
                        return p + r + x + y + a + b + late + z;
                    }
                    abstract static class B { abstract void n(int unused); }
                    record R(int c) { R { } }
                }
                """;
        assertEquals(
                List.of(
                        "4:15 style/LocalCanBeFinal Parameter 'p' can be final",
                        "4:57 style/LocalCanBeFinal Parameter 's' can be final",
                        "6:13 style/LocalCanBeFinal Variable 'x' can be final",
                        "13:18 style/LocalCanBeFinal Variable 'k' can be final",
                        "14:21 style/LocalCanBeFinal Variable 'e' can be final",
                        "15:53 style/LocalCanBeFinal Parameter 'e' can be final",
                        "16:18 style/LocalCanBeFinal Variable 'run' can be final",
                        "16:36 style/LocalCanBeFinal Variable 'inLambda' can be final"
                ),
                t.findings(in)
        );
        var fixes = t.check(in);
        assertTrue(fixes.getFirst().fix().apply(in).contains("int m(final int p, int q"));
        assertTrue(fixes.get(1).fix().apply(in).contains("@Deprecated final String s"));
        assertTrue(fixes.get(2).fix().apply(in).contains("final var x = 1;"));
        assertTrue(fixes.get(4).fix().apply(in).contains("for (final String e :"));
        assertEquals(List.of(), RuleTester.of(new LocalCanBeFinal()).findings(in), "off by default");
    }

    @Test
    void unnecessaryFullyQualifiedNameOnlyWhereTheSimpleNameMeansTheSameType() {
        RuleTester t = RuleTester.of(new UnnecessaryFullyQualifiedName()).withTypes();
        String in = """
                import java.util.List;
                import java.util.Map;
                import java.util.Objects;

                class A {
                    java.util.List<java.lang.String> a = java.util.List.of();
                    java.util.Map.Entry<String, String> e;
                    java.util.Set<String> notImported;
                    java.awt.List awt;
                    Object o = java.util.Objects.requireNonNull("x");
                    void obscured(Object Objects) { java.util.Objects.hash(1); }
                    class Inner { java.util.Map<String, String> shadowed; class Map {} }
                    record R(java.util.List<String> l) {}
                    enum E { X }
                }
                """;
        assertEquals(
                List.of(
                        "6:5 style/UnnecessaryFullyQualifiedName 'java.util.List' can be 'List'",
                        "6:20 style/UnnecessaryFullyQualifiedName 'java.lang.String' can be 'String'",
                        "6:42 style/UnnecessaryFullyQualifiedName 'java.util.List' can be 'List'",
                        "7:5 style/UnnecessaryFullyQualifiedName 'java.util.Map' can be 'Map'",
                        "10:16 style/UnnecessaryFullyQualifiedName 'java.util.Objects' can be 'Objects'",
                        "13:14 style/UnnecessaryFullyQualifiedName 'java.util.List' can be 'List'"
                ),
                t.findings(in),
                "not: a type that is not imported, another List, a variable or nested class with the name"
        );
        assertTrue(
                t.format(in).contains("    List<String> a = List.of();\n    Map.Entry<String, String> e;\n"),
                "applied by default"
        );
        assertEquals(List.of(), t.findings("""
                class A { java.lang.String s = missing(); }
                """), "javac reports an error: not certain");
    }

    @Test
    void fullyQualifiedNameCanBeImportedOnlyWhereTheImportChangesNothingElse() {
        RuleTester t = RuleTester.of(new FullyQualifiedNameCanBeImported()).withTypes();
        String in = """
                import java.util.List;

                /** Uses {@link Instant}. */
                class A {
                    java.util.Set<String> s = new java.util.HashSet<>();
                    java.util.List<String> l;
                    java.awt.List awt;
                    java.util.Date d;
                    java.sql.Date sd;
                    java.time.Instant i;
                    java.util.function.Function<String, String> f;
                }
                """;
        assertEquals(
                List.of(
                        "5:5 style/FullyQualifiedNameCanBeImported 'java.util.Set' can be 'Set' with an import",
                        "5:35 style/FullyQualifiedNameCanBeImported 'java.util.HashSet' can be 'HashSet' with an "
                                + "import",
                        "8:5 style/FullyQualifiedNameCanBeImported 'java.util.Date' can be 'Date' with an import",
                        "11:5 style/FullyQualifiedNameCanBeImported 'java.util.function.Function' can be 'Function' "
                                + "with an import"
                ),
                t.findings(in),
                "not: an imported name, another List, the second Date, a name in Javadoc"
        );
        String fixed = t.check(in).getFirst().fix().apply(in);
        assertTrue(fixed.startsWith("import java.util.List;\nimport java.util.Set;\n"), fixed);
        assertTrue(fixed.contains("\n    Set<String> s = new java.util.HashSet<>();"), fixed);
        assertEquals(List.of(), t.findings(t.format(in)), "applied");
        assertEquals(List.of(), t.findings("""
                class A {
                    java.util.Set<String> s;
                    class Set {}
                }
                """), "a nested class has the name");
    }

    @Test
    void onDemandImportIsOffByDefaultAndItsFixImportsWhatIsUsed() {
        String in = """
                import java.io.*;
                import java.util.*;
                import java.util.concurrent.*;
                import static java.util.Objects.*;

                /** Reads with a {@link Reader}. */
                class A {
                    List<Map<String, Integer>> l = new ArrayList<>();
                    File f;
                    int h = hash(1);
                }
                """;
        assertEquals(List.of(), RuleTester.of(new OnDemandImport()).withTypes().findings(in), "off by default");
        RuleTester t = RuleTester.of(new OnDemandImport())
                .withTypes()
                .config("{\"linter\": {\"rules\": {\"style\": {\"OnDemandImport\": \"warn\"}}}}");
        var found = t.check(in);
        assertEquals(
                List.of(
                        "1:1 style/OnDemandImport Wildcard import 'java.io.*'",
                        "2:1 style/OnDemandImport Wildcard import 'java.util.*'",
                        "3:1 style/OnDemandImport Wildcard import 'java.util.concurrent.*'",
                        "4:1 style/OnDemandImport Wildcard import 'java.util.Objects.*'"
                ),
                found.stream().map(Finding::brief).toList()
        );
        assertTrue(
                found.getFirst()
                        .fix()
                        .apply(in)
                        .startsWith("import java.io.File;\nimport java.io.Reader;\nimport java.util.*;"),
                "Reader is only in Javadoc"
        );
        assertTrue(found.get(1)
                .fix()
                .apply(in)
                .contains("import java.util.ArrayList;\nimport java.util.List;\nimport java.util.Map;\n"));
        assertTrue(found.get(2).fix().apply(in).contains("import java.util.*;\nimport static"), "unused: removed");
        assertTrue(
                found.get(3).fix().apply(in).contains("import static java.util.Objects.hash;\n"),
                "static: the members used"
        );
        assertTrue(
                assertThrows(FormatException.class, () -> RuleTester.of(new OnDemandImport())
                        .config("{\"imports\": {\"wildcardThreshold\": 5}, \"linter\": {\"rules\": {\"style\": "
                                + "{\"OnDemandImport\": \"warn\"}}}}")
                        .findings("class A {}"))
                        .getMessage()
                        .contains("turn one of them off")
        );
    }

    @Test
    void redundantSuppressionFlagsUncheckedOnlyWhereJavacHasNoWarning() {
        RuleTester t = RuleTester.of(new RedundantSuppression()).withTypes();
        String in = """
                import java.util.ArrayList;
                import java.util.List;

                class A {
                    @SuppressWarnings("unchecked")
                    List<String> needed(Object o) { return (List<String>) o; }

                    @SuppressWarnings("unchecked")
                    List<String> redundant(List<String> l) { return l; }

                    @SuppressWarnings({"rawtypes", "unchecked"})
                    List<String> rawButChecked() { List l = new ArrayList(); return new ArrayList<>(); }

                    void local(Object o) {
                        @SuppressWarnings(value = "unchecked") List<String> l = (List<String>) o;
                        @SuppressWarnings("unchecked") List<String> m = new ArrayList<>();
                    }

                    @SuppressWarnings("unchecked")
                    static class Outer {
                        @SuppressWarnings("unchecked")
                        List<String> inner(Object o) { return (List<String>) o; }
                    }
                }
                """;
        assertEquals(
                List.of(
                        "8:23 complexity/RedundantSuppression Redundant suppression: javac reports no unchecked "
                                + "warning here",
                        "11:36 complexity/RedundantSuppression Redundant suppression: javac reports no unchecked "
                                + "warning here",
                        "16:27 complexity/RedundantSuppression Redundant suppression: javac reports no unchecked "
                                + "warning here"
                ),
                t.findings(in),
                "a warning inside nested suppressions keeps both"
        );
        var fixes = t.check(in);
        assertTrue(
                fixes.getFirst().fix().apply(in).contains("\n\n    List<String> redundant("),
                fixes.getFirst().fix().apply(in)
        );
        assertTrue(fixes.get(1).fix().apply(in).contains("@SuppressWarnings({\"rawtypes\"})"));
        assertTrue(fixes.get(2).fix().apply(in).contains("\n        List<String> m = new"));

        assertEquals(List.of(), t.findings("""
                import java.util.List;

                class A {
                    static final String KEY = "unchecked";
                    @SuppressWarnings(KEY) List<String> a(List<String> l) { return l; }
                    @SuppressWarnings("unchecked") List<String> b(List<String> l) { return l; }
                }
                """), "a value that is not a literal: not certain");
        assertEquals(List.of(), t.findings("""
                class A {
                    @SuppressWarnings("unchecked") int a() { return missing(); }
                }
                """), "javac reports an error: not certain");
        assertEquals(List.of(), t.findings("""
                import java.util.List;

                class A {
                    record R(@SuppressWarnings("unchecked") List<String> l) {}
                    @SuppressWarnings("unchecked") List<String> b(List<String> l) { return l; }
                }
                """), "javac copies a record component's annotations: not certain");
    }

    @Test
    void quickFixAppliesTheFixesOfTheRulesItNames() {
        String in = """
                import java.util.List;

                class A implements Comparable<A> {
                    public int compareTo(A o) { return 0; }
                    public String toString() { return ""; }
                    String first(List<String> l) { return l.get(0); }
                    String last(List<String> l) { return l.get(l.size() - 1); }
                    boolean eq(String a, String b) { return a == b; }
                }
                """;
        RuleTester t = RuleTester.withBuiltins().withTypes().config("""
                { "linter": { "quickFix": {
                  "style": ["MissingOverrideAnnotation", "SequencedCollectionMethodCanBeUsed", "UnusedImport"]
                } } }
                """);
        t.assertFormats(in, """
                import java.util.List;

                class A implements Comparable<A> {
                    @Override
                    public int compareTo(A o) {
                        return 0;
                    }

                    @Override
                    public String toString() {
                        return "";
                    }

                    String first(List<String> l) {
                        return l.getFirst();
                    }

                    String last(List<String> l) {
                        return l.getLast();
                    }

                    boolean eq(String a, String b) {
                        return a == b;
                    }
                }
                """);
        String without = RuleTester.withBuiltins().withTypes().format(in);
        assertTrue(without.contains("return l.get(0);"), "off without quickFix");
        assertTrue(without.contains("@Override"), "always on");
    }

    @Test
    void redundantTypeArgumentsAreRemovedByDefault() {
        String in = """
                import java.util.Arrays;
                import java.util.Collections;
                import java.util.List;

                class A {
                    List<List<String>> l = Arrays.<List<String>>asList(Collections.<String>emptyList());

                    void f() {
                        this.<Object>all("a");
                    }

                    @SafeVarargs
                    private <T> void all(T... a) {
                    }
                }
                """;
        String out = RuleTester.withBuiltins().withTypes().format(in);
        assertTrue(out.contains("l = Arrays.asList(Collections.emptyList());"), out);
        assertTrue(out.contains("this.<Object>all(\"a\");"), "the array would be a String[]");
        String off = RuleTester.withBuiltins()
                .withTypes()
                .config("{ \"linter\": { \"rules\": { \"complexity\": { \"RedundantTypeArguments\": \"off\" } } } }")
                .format(in);
        assertTrue(off.contains("Arrays.<List<String>>asList(Collections.<String>emptyList())"), off);
    }

    @Test
    void typeArgumentsWithAWildcardThatJavacWritesOutAreRedundant() {
        String out = RuleTester.withBuiltins().withTypes().format("""
                import java.util.Optional;
                import java.util.function.Supplier;

                class A {
                    static <T> Optional<T> of(Supplier<? extends T> s) {
                        return Optional.of(s.get());
                    }

                    Object f(boolean b, Object o, Optional<?> other) {
                        return A.<Optional<?>>of(() -> b ? Optional.of(o) : other).<Object>flatMap(x -> x);
                    }

                    Object g(String s) {
                        return A.<Object>of(() -> s).map(x -> x);
                    }
                }
                """);
        assertTrue(out.contains("A.of(() -> b ? Optional.of(o) : other)"), out);
        assertTrue(out.contains("A.<Object>of(() -> s)"), "it would be an Optional<String>");
    }

    @Test
    void linesAreBrokenAsTheyAreAfterTheFixes() {
        String out = RuleTester.withBuiltins().withTypes().format("""
                import java.util.List;
                import java.util.stream.Stream;

                class A {
                    List<String> f(List<String> theLines) {
                        return theLines.stream()
                                .flatMap(theLine -> split(theLine, (String) null, (String) null, (String) null, (String) null, "a"))
                                .toList();
                    }

                    Stream<String> split(String a, String b, String c, String d, String e, String f) {
                        return Stream.of(a);
                    }
                }
                """);
        assertTrue(
                out.contains("                .flatMap(theLine -> split(theLine, null, null, null, null, \"a\"))\n"),
                out
        );
    }

    @Test
    void redundantCastsOfNullAreFixedTogether() {
        String out = RuleTester.withBuiltins().withTypes().format("""
                class A {
                    String f(String a, String b) {
                        f((String) null, (String) null);
                        g((String) null, (String) null);
                        return(String) null;
                    }

                    void g(String a, String b) {
                    }

                    void g(Integer a, Integer b) {
                    }
                }
                """);
        assertTrue(out.contains("f(null, null);"), out);
        assertTrue(out.contains("g(null, (String) null);"), out);
        assertTrue(out.contains("return null;"), out);
    }

    @Test
    void diamondsAndRedundantCastsAreFixedByDefault() {
        String out = RuleTester.withBuiltins().withTypes().format("""
                import java.util.ArrayList;
                import java.util.List;

                class A {
                    List<String> l = new ArrayList<String>();

                    int f(String s, int a, int b, int[] c) {
                        int n = (int) (a + b);
                        int m = ((String) s).length() * (int) (a + b) + ((int[]) c)[0];
                        int k = (/* why */ (String) s).length();
                        return n + m + k;
                    }
                }
                """);
        assertTrue(out.contains("l = new ArrayList<>();"), out);
        assertTrue(out.contains("int n = a + b;"), out);
        assertTrue(out.contains("int m = s.length() * (a + b) + c[0];"), out);
        assertTrue(out.contains("/* why */ (String) s"), out);
    }

    @Test
    void quickFixNamesAreChecked() {
        RuntimeException e = assertThrows(RuntimeException.class, () -> RuleTester.withBuiltins()
                .config("{ \"linter\": { \"quickFix\": { \"correctness\": [\"MissingOverrideAnnotation\"] } } }")
                .format("class A {}\n"));
        assertTrue(e.getMessage().contains("MissingOverrideAnnotation is in category \"style\""), e.getMessage());
        e = assertThrows(RuntimeException.class, () -> RuleTester.withBuiltins()
                .config("{ \"linter\": { \"quickFix\": { \"style\": [\"NoSuchRule\"] } } }")
                .format("class A {}\n"));
        assertTrue(e.getMessage().contains("no rule named NoSuchRule"), e.getMessage());
    }

    @Test
    void typeAwareRulesAreSkippedWithoutTypes() {
        assertEquals(
                List.of(),
                RuleTester.of(new StringEquality())
                        .findings("class A { boolean eq(String a, String b) { return a == b; } }")
        );
    }

    @Test
    void equalsWithoutHashCodeAndTheOtherWayRound() {
        RuleTester t = RuleTester.of(new EqualsAndHashcode());
        assertEquals(
                List.of(
                        "1:26 correctness/EqualsAndHashcode Class overrides 'equals(Object)' but not 'hashCode()'",
                        "2:22 correctness/EqualsAndHashcode Class overrides 'hashCode()' but not 'equals(Object)'",
                        "5:34 correctness/EqualsAndHashcode Class overrides 'equals(Object)' but not 'hashCode()'"
                ),
                t.findings("""
                        class A { public boolean equals(Object o) { return false; } }
                        class B { public int hashCode() { return 1; } }
                        class C { public boolean equals(Object o) { return false; } public int hashCode() { return 1; } }
                        class D { public boolean equals(D o) { return false; } static int hashCode(int x) { return x; } }
                        record R(int x) { public boolean equals(Object o) { return false; } }
                        interface I { boolean equals(Object o); }""")
        );
    }

    @Test
    void deprecatedWithoutItsJavadocTagAndTheOtherWayRound() {
        RuleTester t = RuleTester.of(new DeprecatedWithoutJavadoc());
        assertEquals(
                List.of(
                        "2:5 style/DeprecatedWithoutJavadoc 'f' is @Deprecated but its Javadoc has no @deprecated tag"
                                + " saying what to use instead",
                        "4:10 style/DeprecatedWithoutJavadoc 'g' has a @deprecated Javadoc tag but no @Deprecated",
                        "7:9 style/DeprecatedWithoutJavadoc 'x' has a @deprecated Javadoc tag but no @Deprecated",
                        "9:5 style/DeprecatedWithoutJavadoc 'B' is @Deprecated but its Javadoc has no @deprecated tag"
                                + " saying what to use instead"
                ),
                t.findings("""
                        class A {
                            @Deprecated void f() {}
                            /** @deprecated use {@link #f()} */
                            void g() {}
                            /**
                             * @deprecated gone */
                            int x;
                            /** @deprecated use h */ @Deprecated void h() {}
                            @Deprecated class B {}
                            void local() { @Deprecated int y = 0; }
                        }""")
        );
    }
}
