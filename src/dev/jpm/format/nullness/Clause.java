package dev.jpm.format.nullness;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A clause of a method contract, as {@code @Contract("null, _ -> fail")} has them: when the arguments are {@code args},
 * the method does {@code effect}.
 *
 * @param param the parameter, from 0, that {@link Effect#PARAM} returns
 */
public record Clause(List<Arg> args, Effect effect, int param) {
    /**
     * What a clause says about an argument.
     */
    public enum Arg {
        ANY("_"), NULL("null"), NOT_NULL("!null"), TRUE("true"), FALSE("false");

        final String text;

        Arg(String text) {
            this.text = text;
        }

        Arg opposite() {
            return switch (this) {
                case ANY -> ANY;
                case NULL -> NOT_NULL;
                case NOT_NULL -> NULL;
                case TRUE -> FALSE;
                case FALSE -> TRUE;
            };
        }
    }

    /**
     * What a method does: return a value, or {@code fail}, which is to throw.
     */
    public enum Effect {
        ANY("_"), NULL("null"), NOT_NULL("!null"), TRUE("true"), FALSE("false"), FAIL("fail"), THIS("this"), NEW("new"),
        PARAM("param");

        final String text;

        Effect(String text) {
            this.text = text;
        }
    }

    public Clause {
        args = List.copyOf(args);
    }

    /**
     * True if the clause holds whatever the arguments are.
     */
    public boolean unconditional() {
        return args.stream().allMatch(a -> a == Arg.ANY);
    }

    /**
     * The clauses of {@code contract}, the value of a {@code @Contract}.
     *
     * @throws IllegalArgumentException if it does not have a contract's syntax; the message says why
     */
    public static List<Clause> parse(String contract) {
        List<Clause> out = new ArrayList<>();
        if (contract.isBlank()) return out;
        String[] clauses = contract.split(";", -1);
        for (int k = 0; k < clauses.length; k++) {
            String c = clauses[k].strip();
            if (c.isEmpty() && k == clauses.length - 1) break;
            int arrow = c.indexOf("->");
            if (arrow < 0) throw new IllegalArgumentException("A contract clause must be in the form 'args -> effect'");
            String left = c.substring(0, arrow).strip();
            List<Arg> args = new ArrayList<>();
            if (!left.isEmpty()) for (String a : left.split(",", -1)) args.add(arg(a.strip()));
            out.add(effect(args, c.substring(arrow + 2).strip()));
        }
        return out;
    }

    private static Arg arg(String text) {
        for (Arg a : Arg.values()) if (a.text.equals(text)) return a;
        throw new IllegalArgumentException("A constraint is one of null, !null, true, false and _, not '" + text + "'");
    }

    private static Clause effect(List<Arg> args, String text) {
        if (text.matches("param[1-9]\\d{0,2}"))
            return new Clause(args, Effect.PARAM, Integer.parseInt(text.substring(5)) - 1);
        for (Effect e : Effect.values()) if (e != Effect.PARAM && e.text.equals(text)) return new Clause(args, e, -1);
        throw new IllegalArgumentException(
                "A return value is one of null, !null, true, false, this, new, paramN, fail and _, not '" + text + "'");
    }

    @Override
    public String toString() {
        return args.stream().map(a -> a.text).collect(Collectors.joining(", ")) + (args.isEmpty() ? "" : " ") + "-> "
                + effect.text + (effect == Effect.PARAM ? param + 1 : "");
    }
}
