package dev.jpm.format.nullness;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What a string that is not null may be: one of {@code all}, or if {@code others} anything but those.
 */
public record Words(Set<String> all, boolean others) {
    /**
     * More strings than this are not told apart.
     */
    private static final int MAX = 16;

    static Words of(String word) {
        return new Words(Set.of(word), false);
    }

    /**
     * True if every string in {@code o} is in this.
     */
    boolean covers(Words o) {
        if (!others) return !o.others && all.containsAll(o.all);
        return o.others ? o.all.containsAll(all) : o.all.stream().noneMatch(all::contains);
    }

    /**
     * What is in this or in {@code o}, or null if that may be anything.
     */
    static Words or(Words a, Words b) {
        if (a == null || b == null) return null;
        Set<String> out = new HashSet<>();
        if (!a.others && !b.others) {
            out.addAll(a.all);
            out.addAll(b.all);
            return out.size() > MAX ? null : new Words(Set.copyOf(out), false);
        }
        Words open = a.others ? a : b, other = open == a ? b : a;
        for (String w : open.all)
            if (other.all.contains(w) == other.others) out.add(w);
        return out.isEmpty() ? null : new Words(Set.copyOf(out), true);
    }

    /**
     * {@code words}, or anything if it is null, without {@code o}, which are few: null if that does not say anything.
     */
    static Words without(Words words, Set<String> o) {
        if (words != null && !words.others)
            return new Words(
                    words.all.stream().filter(w -> !o.contains(w)).collect(Collectors.toUnmodifiableSet()),
                    false
            );
        Set<String> out = new HashSet<>(o);
        if (words != null) out.addAll(words.all);
        return out.size() > MAX ? words : new Words(Set.copyOf(out), true);
    }

    /**
     * What is in both of {@code words}, which may be null for anything, and {@code o}.
     */
    static Words and(Words words, Words o) {
        if (words == null) return o;
        if (o == null) return words;
        if (o.others) return without(words, o.all);
        return words.others
                ? without(o, words.all)
                : new Words(o.all.stream().filter(words.all::contains).collect(Collectors.toUnmodifiableSet()), false);
    }

    /**
     * What {@code receiver.name(argument)} gives, or null if that depends on which strings they are; {@code argument} is null if
     * nothing is known of it or there is none.
     */
    static Boolean ask(String name, Words receiver, Words argument) {
        if (receiver == null || receiver.all.isEmpty() && !receiver.others) return null;
        if (name.equals("isEmpty")) return ask("equals", receiver, of(""));
        if (name.equals("isBlank")) {
            if (receiver.others) return null;
            Set<Boolean> out = receiver.all.stream().map(String::isBlank).collect(Collectors.toSet());
            return out.size() == 1 ? out.iterator().next() : null;
        }
        if (argument == null || argument.all.isEmpty() && !argument.others) return null;
        if (receiver.others || argument.others) {
            if (!name.equals("equals") || receiver.others && argument.others) return null;
            Words open = receiver.others ? receiver : argument, some = receiver.others ? argument : receiver;
            return open.all.containsAll(some.all) ? false : null;
        }
        Set<Boolean> out = new HashSet<>();
        for (String a : receiver.all)
            for (String b : argument.all) out.add(ask(name, a, b));
        return out.size() == 1 ? out.iterator().next() : null;
    }

    private static boolean ask(String name, String a, String b) {
        return switch (name) {
            case "equals" -> a.equals(b);
            case "equalsIgnoreCase" -> a.equalsIgnoreCase(b);
            case "startsWith" -> a.startsWith(b);
            case "endsWith" -> a.endsWith(b);
            case "contains" -> a.contains(b);
            default -> throw new IllegalArgumentException(name);
        };
    }

    /**
     * What is left of {@code words} where {@code words.name(argument)} is {@code outcome}, for a known {@code argument}.
     */
    static Words where(Words words, String name, String argument, boolean outcome) {
        if (name.equals("equals")) return outcome ? and(words, of(argument)) : without(words, Set.of(argument));
        if (words == null || words.others) return words;
        return new Words(
                words.all.stream()
                        .filter(
                                w -> name.equals("isBlank") ? w.isBlank() == outcome : ask(name, w, argument) == outcome
                        )
                        .collect(Collectors.toUnmodifiableSet()),
                false
        );
    }
}
