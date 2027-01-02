package dev.jpm.format.nullness;

import com.sun.source.tree.Tree;

import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

/**
 * The integers {@code from} to {@code to}, both included: what a value may be.
 */
public record Range(long from, long to) {
    static Range of(long value) {
        return new Range(value, value);
    }

    /**
     * What a value of {@code type} may be, if it is an integer, a character or a box of one; else null.
     */
    public static Range of(TypeMirror type) {
        if (type == null) return null;
        String name = type instanceof DeclaredType d ? d.asElement().toString() : type.getKind().toString();
        return switch (name) {
            case "BYTE", "java.lang.Byte" -> new Range(Byte.MIN_VALUE, Byte.MAX_VALUE);
            case "SHORT", "java.lang.Short" -> new Range(Short.MIN_VALUE, Short.MAX_VALUE);
            case "CHAR", "java.lang.Character" -> new Range(Character.MIN_VALUE, Character.MAX_VALUE);
            case "INT", "java.lang.Integer" -> new Range(Integer.MIN_VALUE, Integer.MAX_VALUE);
            case "LONG", "java.lang.Long" -> new Range(Long.MIN_VALUE, Long.MAX_VALUE);
            default -> null;
        };
    }

    public boolean isOne() {
        return from == to;
    }

    boolean within(Range o) {
        return from >= o.from && to <= o.to;
    }

    /**
     * What is in both, or null if nothing is.
     */
    public Range and(Range o) {
        long a = Math.max(from, o.from), b = Math.min(to, o.to);
        return a > b ? null : new Range(a, b);
    }

    /**
     * The smallest range that has both.
     */
    public Range or(Range o) {
        return new Range(Math.min(from, o.from), Math.max(to, o.to));
    }

    /**
     * This without {@code o}, or null if nothing is left; all of it if {@code o} is in the middle.
     */
    Range without(Range o) {
        if (within(o)) return null;
        if (and(o) == null) return this;
        if (o.from <= from) return new Range(o.to + 1, to);
        return o.to >= to ? new Range(from, o.from - 1) : this;
    }

    /**
     * What of this is less than something in {@code o}, or null.
     */
    Range below(Range o) {
        return o.to == Long.MIN_VALUE ? null : and(new Range(Long.MIN_VALUE, o.to - 1));
    }

    /**
     * What of this is greater than something in {@code o}, or null.
     */
    Range above(Range o) {
        return o.from == Long.MAX_VALUE ? null : and(new Range(o.from + 1, Long.MAX_VALUE));
    }

    /**
     * What {@code kind}, an operator, gives for numbers in this and in {@code o}, as mathematics has it; null if that is not
     * known or does not fit into a {@code long}.
     */
    Range with(Tree.Kind kind, Range o) {
        try {
            return switch (kind) {
                case PLUS, PLUS_ASSIGNMENT -> new Range(Math.addExact(from, o.from), Math.addExact(to, o.to));
                case MINUS, MINUS_ASSIGNMENT -> new Range(
                        Math.subtractExact(from, o.to),
                        Math.subtractExact(to, o.from)
                );
                case MULTIPLY, MULTIPLY_ASSIGNMENT -> {
                    long a = Math.multiplyExact(from, o.from), b = Math.multiplyExact(from, o.to);
                    long c = Math.multiplyExact(to, o.from), d = Math.multiplyExact(to, o.to);
                    yield new Range(Math.min(Math.min(a, b), Math.min(c, d)), Math.max(Math.max(a, b), Math.max(c, d)));
                }
                case DIVIDE, DIVIDE_ASSIGNMENT -> !o.isOne() || o.from <= 0
                        ? null
                        : new Range(from / o.from, to / o.from);
                case REMAINDER, REMAINDER_ASSIGNMENT -> !o.isOne() || o.from <= 0
                        ? null
                        : from >= 0 && to < o.from
                                ? this
                                : new Range(from < 0 ? 1 - o.from : 0, to > 0 ? o.from - 1 : 0);
                case AND, AND_ASSIGNMENT -> from >= 0 && o.from >= 0
                        ? new Range(0, Math.min(to, o.to))
                        : from >= 0 ? new Range(0, to)
                        : o.from >= 0 ? new Range(0, o.to)
                        : null;
                default -> null;
            };
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /**
     * In words, for a value that may be any of {@code all}: {@code less than 1}.
     */
    public String describe(Range all) {
        boolean chars = all.equals(new Range(Character.MIN_VALUE, Character.MAX_VALUE));
        if (isOne()) return text(from, chars);
        if (from == all.from) return to == all.to ? "anything" : "less than " + text(to + 1, chars);
        return to == all.to ? "greater than " + text(from - 1, chars) : text(from, chars) + " to " + text(to, chars);
    }

    private static String text(long n, boolean isChar) {
        return isChar && n > ' ' && n < 127 ? "'" + (char) n + "'" : Long.toString(n);
    }
}
