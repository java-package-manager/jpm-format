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
     * The clause of {@code clauses} that says the result is an object whatever the arguments are, if those before it do not
     * say that it may be null; else null.
     */
    public static Clause neverNull(List<Clause> clauses) {
        for (Clause c : clauses) {
            switch (c.effect) {
                case ANY, NULL, PARAM -> {
                    return null;
                }
                case NOT_NULL, NEW, THIS -> {
                    if (c.unconditional()) return c;
                }
                default -> {
                }
            }
        }
        return null;
    }

    /**
     * The clause of {@code others}, the contract of an overridden method, that says something else than this one of
     * {@code own} for the same arguments; or null. A method may promise more than the one it overrides, and may throw.
     */
    public Clause contradicted(List<Clause> own, List<Clause> others) {
        for (Clause o : others) {
            List<Arg> both = common(args, o.args);
            if (both == null || !excludes(o, both)) continue;
            boolean first = own.subList(0, own.indexOf(this)).stream().allMatch(c -> common(c.args, both) == null)
                    && others.subList(0, others.indexOf(o)).stream().allMatch(c -> common(c.args, both) == null);
            if (first) return o;
        }
        return null;
    }

    /**
     * True if {@code o} says nothing that this clause does not say, too.
     */
    public boolean implies(Clause o) {
        if (args.size() != o.args.size()) return false;
        for (int k = 0; k < args.size(); k++)
            if (args.get(k) != Arg.ANY && args.get(k) != o.args.get(k)) return false;
        return o.effect == Effect.ANY
                || effect == o.effect && param == o.param
                || o.effect == Effect.NOT_NULL && (effect == Effect.NEW || effect == Effect.THIS);
    }

    /**
     * The arguments both {@code a} and {@code b} are about, or null if there are none.
     */
    private static List<Arg> common(List<Arg> a, List<Arg> b) {
        List<Arg> out = new ArrayList<>();
        for (int k = 0; k < a.size(); k++) {
            Arg x = a.get(k), y = b.get(k);
            if (x != Arg.ANY && y != Arg.ANY && x != y) return null;
            out.add(x == Arg.ANY ? y : x);
        }
        return out;
    }

    /**
     * True if a method called with {@code when} cannot do both what this clause and what {@code o} says.
     */
    private boolean excludes(Clause o, List<Arg> when) {
        if (effect == Effect.ANY || o.effect == Effect.ANY || effect == Effect.FAIL) return false;
        if (o.effect == Effect.FAIL) return true;
        String x = result(when), y = o.result(when);
        if (x.equals(y)) return false;
        if (x.equals("null") || y.equals("null")) return !x.startsWith("param") && !y.startsWith("param");
        return effect == Effect.NEW && (o.effect == Effect.THIS || o.effect == Effect.PARAM)
                || o.effect == Effect.NEW && (effect == Effect.THIS || effect == Effect.PARAM)
                || effect == Effect.TRUE && o.effect == Effect.FALSE
                || effect == Effect.FALSE && o.effect == Effect.TRUE;
    }

    /**
     * What this clause returns for {@code when}: a parameter that is known to be null is that.
     */
    private String result(List<Arg> when) {
        if (effect != Effect.PARAM) return effect.text;
        Arg p = when.get(param);
        return p == Arg.NULL ? "null" : p == Arg.NOT_NULL ? "!null" : "param" + (param + 1);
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
            if (!left.isEmpty())
                for (String a : left.split(",", -1)) args.add(arg(a.strip()));
            out.add(effect(args, c.substring(arrow + 2).strip()));
        }
        return out;
    }

    private static Arg arg(String text) {
        for (Arg a : Arg.values())
            if (a.text.equals(text)) return a;
        throw new IllegalArgumentException("A constraint is one of null, !null, true, false and _, not '" + text + "'");
    }

    private static Clause effect(List<Arg> args, String text) {
        if (text.matches("param[1-9]\\d{0,2}"))
            return new Clause(args, Effect.PARAM, Integer.parseInt(text.substring(5)) - 1);
        for (Effect e : Effect.values())
            if (e != Effect.PARAM && e.text.equals(text)) return new Clause(args, e, -1);
        throw new IllegalArgumentException(
                "A return value is one of null, !null, true, false, this, new, paramN, fail and _, not '" + text + "'"
        );
    }

    @Override
    public String toString() {
        return args.stream().map(a -> a.text).collect(Collectors.joining(", ")) + (args.isEmpty() ? "" : " ")
                + "-> " + effect.text + (effect == Effect.PARAM ? param + 1 : "");
    }
}
