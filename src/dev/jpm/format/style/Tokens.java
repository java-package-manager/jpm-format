package dev.jpm.format.style;

import java.util.ArrayList;
import java.util.List;

/**
 * The tokens of a Java source, comments included, for the layout engine ({@link Layout}). Only what the layout needs
 * is told apart: words (identifiers, keywords and literals that are words), numbers, strings, characters, text
 * blocks, comments and operators. Operators are read longest first; {@link Syntax} splits {@code >>} and
 * {@code >>>} where they close type arguments.
 */
final class Tokens {
    enum Kind {
        WORD, NUMBER, STRING, CHAR, TEXT_BLOCK, LINE_COMMENT, BLOCK_COMMENT, OP
    }

    /**
     * A token at {@code [start, end)} of the source.
     */
    record Token(Kind kind, int start, int end, String text) {
        boolean comment() {
            return kind == Kind.LINE_COMMENT || kind == Kind.BLOCK_COMMENT;
        }

        boolean is(String s) {
            return text.equals(s);
        }

        boolean op(String s) {
            return kind == Kind.OP && text.equals(s);
        }

        boolean word(String s) {
            return kind == Kind.WORD && text.equals(s);
        }
    }

    private static final String[] OPERATORS = {
        ">>>=", "<<=", ">>=", ">>>", "...", "->", "::", "++", "--", "&&", "||", "==", "!=", "<=", ">=", "+=", "-=",
        "*=", "/=", "%=", "&=", "|=", "^=", "<<", ">>"
    };

    /**
     * The characters below 128, by code: letters, digits, {@code _}, {@code $} and what else is part of a Java word.
     */
    private static final boolean[] WORD_PART = new boolean[128];
    /**
     * The operators of one character, by code, so that they need no string of their own.
     */
    private static final String[] SINGLE = new String[128];

    static {
        for (char c = 0; c < 128; c++) {
            WORD_PART[c] = Character.isJavaIdentifierPart(c) || c == '\\';
            SINGLE[c] = String.valueOf(c);
        }
    }

    private Tokens() {
    }

    private static boolean isWordPart(char c) {
        return c < 128 ? WORD_PART[c] : Character.isJavaIdentifierPart(c);
    }

    /**
     * The length of the operator at {@code i}.
     */
    private static int operator(String s, int i) {
        char next = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
        if ("=<>&|+-:.".indexOf(next) < 0) return 1;
        for (String op : OPERATORS)
            if (s.startsWith(op, i)) return op.length();
        return 1;
    }

    static List<Token> scan(String s) {
        List<Token> out = new ArrayList<>(s.length() / 6 + 16);
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                i++;
                continue;
            }
            int start = i;
            Kind kind;
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n' && s.charAt(i) != '\r') i++;
                kind = Kind.LINE_COMMENT;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int close = s.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
                kind = Kind.BLOCK_COMMENT;
            } else if (c == '"' && s.startsWith("\"\"\"", i)) {
                i += 3;
                while (i < n && !s.startsWith("\"\"\"", i)) i += s.charAt(i) == '\\' ? 2 : 1;
                i = Math.min(n, i + 3);
                kind = Kind.TEXT_BLOCK;
            } else if (c == '"' || c == '\'') {
                i++;
                while (i < n && s.charAt(i) != c && s.charAt(i) != '\n') i += s.charAt(i) == '\\' ? 2 : 1;
                i = Math.min(n, i + 1);
                kind = c == '"' ? Kind.STRING : Kind.CHAR;
            } else if (Character.isJavaIdentifierStart(c) || c == '\\') {
                i++;
                while (i < n && isWordPart(s.charAt(i))) i++;
                kind = Kind.WORD;
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                boolean hex = c == '0' && i + 1 < n && (s.charAt(i + 1) == 'x' || s.charAt(i + 1) == 'X');
                i++;
                while (i < n) {
                    char d = s.charAt(i);
                    if (Character.isLetterOrDigit(d) || d == '_' || d == '.') {
                        i++;
                        boolean exponent = hex ? d == 'p' || d == 'P' : d == 'e' || d == 'E';
                        if (exponent && i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                    } else {
                        break;
                    }
                }
                kind = Kind.NUMBER;
            } else {
                i += operator(s, i);
                kind = Kind.OP;
            }
            out.add(new Token(kind, start, i, i == start + 1 && c < 128 ? SINGLE[c] : s.substring(start, i)));
        }
        return out;
    }
}
