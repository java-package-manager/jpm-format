package dev.jpm.format.files;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jpm-format's own formatters for {@code .properties}, JSON and XML. Where they follow IntelliJ IDEA's default code
 * style, the expected output is what IntelliJ's {@code format.sh -allowDefaults} makes of the input.
 */
class FileFormatsTest {
    private static void properties(String in, String out) {
        assertEquals(out, PropertiesFormat.format(in, 2));
        assertEquals(out, PropertiesFormat.format(out, 2), "idempotent");
    }

    private static void json(String in, String out) {
        assertEquals(out, JsonFormat.format(in, 2, 2));
        assertEquals(out, JsonFormat.format(out, 2, 2), "idempotent");
    }

    private static void xml(String in, String out) {
        assertEquals(out, XmlFormat.format(in, 4, 2));
        assertEquals(out, XmlFormat.format(out, 4, 2), "idempotent");
    }

    @Test
    void propertiesLikeIntelliJ() {
        properties(
                """
                        # comment
                          ! bang comment
                        key=value
                        key2 = value with spaces  \s
                          indented.key   =   v
                        colon2 : v
                        a    b c
                        key
                          x\t=\ty
                        escaped\\ key=v
                        multi=line one \\
                              line two \\
                          line three
                        key.with.equals=a=b
                        """,
                """
                        # comment
                        ! bang comment
                        key=value
                        key2=value with spaces  \s
                        indented.key=v
                        colon2:v
                        a b c
                        key
                        x=y
                        escaped\\ key=v
                        multi=line one \\
                              line two \\
                          line three
                        key.with.equals=a=b
                        """);
    }

    @Test
    void propertiesKeepBlankLinesUpToTheMaximum() {
        properties("\n\na=1\n\n\n\n# group\nb=2\n   \n\n", "a=1\n\n\n# group\nb=2\n");
        properties("a=1", "a=1");
        assertEquals("a=1\n\nb=2\n", PropertiesFormat.format("a=1\n\n\nb=2\n", 1));
    }

    @Test
    void jsonKeepsItsLineBreaks() {
        json(
                """
                        {"a":1,"b":[1,2,{"c":null}],
                        "d" : {  },
                            "e": [],
                        "f":"x"  ,"g": { "h": true}, "i": [ "j"], "k": {"l": 1 }
                        }
                        """,
                """
                        {
                          "a": 1, "b": [1, 2, { "c": null }],
                          "d": {},
                          "e": [],
                          "f": "x", "g": { "h": true }, "i": ["j"], "k": { "l": 1 }
                        }
                        """);
    }

    @Test
    void jsonClosesOnALineOfItsOwnWhatOpensWithALineBreak() {
        json(
                """
                        {
                          "a": {
                            "b": 1 },
                          "c": [
                            1, 2], "d": {"e":
                            1},
                          "f": { "g": 1, "h": [2
                          ]
                          }
                        }
                        """,
                """
                        {
                          "a": {
                            "b": 1
                          },
                          "c": [
                            1, 2
                          ], "d": { "e":
                            1 },
                          "f": {
                            "g": 1, "h": [
                              2
                            ]
                          }
                        }
                        """);
    }

    @Test
    void jsonIndentsFromTheLineABracketOpensOn() {
        json(
                """
                        [{
                        "a": [
                        1,
                            2
                        ],
                        "b": {"c":
                        {"d": 1}}
                        }]
                        """,
                """
                        [{
                          "a": [
                            1,
                            2
                          ],
                          "b": {
                            "c": { "d": 1 }
                          }
                        }]
                        """);
    }

    @Test
    void jsonPutsEveryEntryOfAnObjectBrokenBetweenEntriesOnALineOfItsOwn() {
        json(
                """
                        {
                          "files": [
                            { "include": ["**/*.md", "cli/src/assets/dev/jpm/*.json", "schema/examples/**"],
                              "steps": [] },
                            { "a": 1, "b": 2 }
                          ],
                          "list": ["a", "b",
                            "c"]
                        }
                        """,
                """
                        {
                          "files": [
                            {
                              "include": ["**/*.md", "cli/src/assets/dev/jpm/*.json", "schema/examples/**"],
                              "steps": []
                            },
                            { "a": 1, "b": 2 }
                          ],
                          "list": ["a", "b",
                            "c"]
                        }
                        """);
    }

    @Test
    void jsonMovesALineBreakAfterAKeyToBeforeIt() {
        json(
                """
                        {
                          "linter": { "rules": { "style":
                            { "NonJavadocComment": "error" } } },
                          "a": 1, "b":
                            [1, 2],
                          "c": // comment
                            { "d": 1 },
                          "e":
                            "a long string on a line of its own"
                        }
                        """,
                """
                        {
                          "linter": { "rules": {
                            "style": { "NonJavadocComment": "error" }
                          } },
                          "a": 1,
                          "b": [1, 2],
                          "c": // comment
                          { "d": 1 },
                          "e":
                          "a long string on a line of its own"
                        }
                        """);
    }

    @Test
    void jsoncCommentsStayWhereTheyAre() {
        json(
                """
                        // leading comment
                        {
                            "a": 1, // trailing
                          /* block */ "b": [1,
                              2],



                          "s": "with \\"quote\\" and // not comment"
                        }
                        """,
                """
                        // leading comment
                        {
                          "a": 1, // trailing
                          /* block */ "b": [1,
                            2],


                          "s": "with \\"quote\\" and // not comment"
                        }
                        """);
    }

    @Test
    void jsonThatDoesNotLexIsLeftAlone() {
        for (String bad : new String[] {"{\"a\": [1, 2}\n", "{\"a\": \"open\n", "/* open\n"}) {
            assertEquals(bad, JsonFormat.format(bad, 2, 2));
        }
    }

    @Test
    void xmlLikeIntelliJ() {
        xml(
                """
                        <?xml version="1.0"?>
                        <project>
                        <a   x="1"  y = "2" >text</a>
                          <b>
                        <c/>
                              <d attr="1"
                        other="2">
                        </d>
                        <!-- comment -->



                        <e><f>v</f></e>
                          </b>
                        </project>
                        """,
                """
                        <?xml version="1.0"?>
                        <project>
                            <a x="1" y="2">text</a>
                            <b>
                                <c/>
                                <d attr="1"
                                   other="2">
                                </d>
                                <!-- comment -->


                                <e>
                                    <f>v</f>
                                </e>
                            </b>
                        </project>
                        """);
    }

    @Test
    void xmlNeverChangesText() {
        xml(
                """
                        <root>
                        <p>Some <b>bold</b> text
                           continues here.</p>
                        <script><![CDATA[
                          if (a < b) { x(); }
                        ]]></script>
                        <pre xml:space="preserve">  keep   this  </pre>
                        <empty>  </empty>
                        <url>https://example.com/a/very/long/url/that/IntelliJ/would/wrap/at/the/right/margin/but/that/changes/the/value</url>
                        </root>
                        """,
                """
                        <root>
                            <p>Some <b>bold</b> text
                           continues here.</p>
                            <script><![CDATA[
                          if (a < b) { x(); }
                        ]]></script>
                            <pre xml:space="preserve">  keep   this  </pre>
                            <empty>  </empty>
                            <url>https://example.com/a/very/long/url/that/IntelliJ/would/wrap/at/the/right/margin/but/that/changes/the/value</url>
                        </root>
                        """);
    }

    @Test
    void xmlCommentsMoveWithTheirElement() {
        xml(
                """
                        <a>
                          <b> <!-- trailing -->
                            <c/><!-- right after -->
                          </b>
                          <!-- one
                          \t   two
                               three -->
                        </a>
                        """,
                """
                        <a>
                            <b> <!-- trailing -->
                                <c/><!-- right after -->
                            </b>
                            <!-- one
                                 two
                                 three -->
                        </a>
                        """);
    }

    @Test
    void xmlThatDoesNotParseIsLeftAlone() {
        for (String bad : new String[] {"<a><b></a>\n", "<a>\n", "text <a/>\n", "<a x=\"1></a>\n"}) {
            assertEquals(bad, XmlFormat.format(bad, 4, 2));
        }
    }

    @Test
    void jsonStyles() {
        String in = "{\"a\":[1,2],\n\n \"b\":{\"c\":\"d\"}, // why\n \"e\": {}, \"f\": [\"long enough to wrap\"]}\n";
        assertEquals("""
                {
                  "a": [
                    1,
                    2
                  ],
                  "b": {
                    "c": "d"
                  }, // why
                  "e": {},
                  "f": [
                    "long enough to wrap"
                  ]
                }
                """, JsonFormat.format(in, "pretty", 2, 2, 120));
        String compact = JsonFormat.format(in, "compact", 2, 2, 24);
        assertEquals("""
                {
                  "a": [1, 2],
                  "b": { "c": "d" }, // why
                  "e": {},
                  "f": [
                    "long enough to wrap"
                  ]
                }
                """, compact);
        assertEquals(compact, JsonFormat.format(compact, "compact", 2, 2, 24), "idempotent");
    }

    @Test
    void jsonSplitsWhatEndsPastTheLineWidth() {
        String in = """
                {
                  "modules": ["annotations", "api", "auth", "server",
                    // tools
                    "build-tools"],
                  "nested": { "short": [1, 2], "long": ["aaaaaaaa", "bbbbbbbb"] },
                  "fits": ["a", "b"], // a comment
                  "text": "a string longer than the line width"
                }
                """;
        String out = """
                {
                  "modules": [
                    "annotations",
                    "api",
                    "auth",
                    "server",
                    // tools
                    "build-tools"
                  ],
                  "nested": {
                    "short": [1, 2],
                    "long": ["aaaaaaaa", "bbbbbbbb"]
                  },
                  "fits": ["a", "b"], // a comment
                  "text": "a string longer than the line width"
                }
                """;
        assertEquals(out, JsonFormat.format(in, "keep", 2, 2, 40));
        assertEquals(out, JsonFormat.format(out, "keep", 2, 2, 40), "idempotent");
        assertEquals(in, JsonFormat.format(in, "keep", 2, 2, 120), "lines within the width keep their breaks");
    }

    @Test
    void jsonSplitsALargeFileInFewPasses() {
        StringBuilder in = new StringBuilder("[\n");
        for (int k = 0; k < 5000; k++) {
            in.append("  {\"id\": ")
                    .append(k)
                    .append(", \"values\": [\"aaaaaaaaaaaaaaaa\", \"bbbbbbbbbbbbbbbb\"],")
                    .append(" \"more\": [\"cccccccccccccccc\", \"dddddddddddddddd\"]}")
                    .append(k < 4999 ? ",\n" : "\n");
        }
        in.append("]\n");
        String out = assertTimeout(Duration.ofSeconds(10), () -> JsonFormat.format(in.toString(), "keep", 2, 2, 80));
        assertTrue(out.lines().allMatch(l -> l.length() <= 80));
        assertEquals(out, JsonFormat.format(out, "keep", 2, 2, 80), "idempotent");
    }

    @Test
    void minifiedXmlOnOneLineIsFormattedInLinearTime() {
        StringBuilder in = new StringBuilder("<project><dependencies>");
        for (int k = 0; k < 20000; k++) {
            in.append("<dependency><groupId>g").append(k).append("</groupId><version>1.0</version></dependency>");
        }
        in.append("</dependencies></project>\n");
        String out = assertTimeout(Duration.ofSeconds(5), () -> XmlFormat.format(in.toString(), 4, 2));
        assertTrue(out.lines().count() > 20000);
        assertEquals(out, XmlFormat.format(out, 4, 2), "idempotent");
    }

    @Test
    void minifiedJsonOnOneLineIsFormattedInLinearTime() {
        StringBuilder in = new StringBuilder("[");
        for (int k = 0; k < 20000; k++) {
            if (k > 0) in.append(',');
            in.append("{\"id\":\"minecraft:block_")
                    .append(k)
                    .append("\",\"hardness\":0.5,\"solid\":false,")
                    .append("\"tags\":[\"a\",\"b\"]}");
        }
        in.append("]");
        for (String style : new String[] {"keep", "compact", "pretty"}) {
            String out = assertTimeout(Duration.ofSeconds(5), () -> JsonFormat.format(in.toString(), style, 2, 2, 100));
            assertTrue(out.lines().count() > 20000, style);
        }
    }

    @Test
    void propertiesWrapAndEncoding() {
        String wrapped = PropertiesFormat.format("k = one two three four five six\n", 2, 20, 4, null);
        assertEquals("k=one two three \\\n    four five six\n", wrapped);
        assertEquals(wrapped, PropertiesFormat.format(wrapped, 2, 20, 4, null), "idempotent");
        assertEquals(
                "a=Gr\\u00FC\\u00DFe\n# K\\u00F6ln\n",
                PropertiesFormat.format("a=Grüße\n# Köln\n", 2, 0, 4, "ISO-8859-1"));
        assertEquals(
                "a=Grüße \\u0041 \\\\u00FC 😀\n",
                PropertiesFormat.format("a=Gr\\u00fc\\u00DFe \\u0041 \\\\u00FC \\uD83D\\uDE00\n", 2, 0, 4, "UTF-8"));
    }
}
