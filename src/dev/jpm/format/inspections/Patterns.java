package dev.jpm.format.inspections;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import java.text.MessageFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Month;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Inspections of what is given to the JDK's date and message classes, which these are asked about.
 */
final class Patterns {
    private Patterns() {
    }

    static List<Inspection> all() {
        return List.of(
                new IncorrectDateTimeFormat(),
                new IncorrectMessageFormat(),
                new UnsupportedChronoFieldUnitCall()
        );
    }

    /**
     * The string that {@code e} always is, or null.
     */
    private static String constant(Scan s, ExpressionTree e) {
        return s.typed() ? Constants.of(s.types(), e) instanceof String t ? t : null : Scan.string(e);
    }

    static final class IncorrectDateTimeFormat extends Inspection {
        IncorrectDateTimeFormat() {
            super(
                    "IncorrectDateTimeFormat",
                    "correctness",
                    Types.OPTIONAL,
                    "A pattern for `DateTimeFormatter.ofPattern` or `DateTimeFormatterBuilder.appendPattern` that the "
                            + "JDK"
                            + " rejects: unknown or too many letters, reserved characters, brackets that do not match."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    boolean pattern = Scan.callsStatic(m, "DateTimeFormatter", "ofPattern")
                            || Scan.calls(m, "appendPattern", 1)
                                    && Calls.in(Calls.method(s, m), "java.time.format.DateTimeFormatterBuilder");
                    if (pattern && !m.getArguments().isEmpty()) check(m.getArguments().getFirst());
                    return super.visitMethodInvocation(m, v);
                }

                private void check(ExpressionTree e) {
                    String pattern = constant(s, e);
                    if (pattern == null) return;
                    try {
                        DateTimeFormatter.ofPattern(pattern);
                    } catch (IllegalArgumentException x) {
                        s.report(e, "Incorrect date pattern: " + x.getMessage());
                    }
                }
            }.run();
        }
    }

    static final class IncorrectMessageFormat extends Inspection {
        IncorrectMessageFormat() {
            super(
                    "IncorrectMessageFormat",
                    "correctness",
                    Types.OPTIONAL,
                    "A `MessageFormat` pattern that the JDK rejects, or with a single `'`, after which nothing is"
                            + " replaced (`''` is an apostrophe), and a call of `MessageFormat.format` whose "
                            + "placeholders"
                            + " do not match its arguments."
            );
        }

        /**
         * What the placeholders of a pattern refer to.
         *
         * @param nested true if a choice may refer to more
         */
        private record Holes(Set<Integer> arguments, boolean nested, boolean unpaired) {
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (Scan.simpleName(n.getIdentifier()).equals("MessageFormat")
                            && !n.getArguments().isEmpty()
                            && (!s.typed() || s.is(n, "java.text.MessageFormat")))
                        check(n.getArguments().getFirst(), null);
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.callsStatic(m, "MessageFormat", "format")
                            && !m.getArguments().isEmpty()
                            && (!s.typed() || Calls.in(Calls.method(s, m), "java.text.MessageFormat"))) {
                        List<? extends ExpressionTree> args = m.getArguments().subList(1, m.getArguments().size());
                        check(
                                m.getArguments().getFirst(),
                                args.size() == 1 && mayBeArray(args.getFirst()) ? null : args
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean mayBeArray(ExpressionTree e) {
                    return s.type(e) == null || s.isArray(e) || Scan.isNull(e);
                }

                private void check(ExpressionTree e, List<? extends ExpressionTree> args) {
                    String pattern = constant(s, e);
                    if (pattern == null) return;
                    try {
                        new MessageFormat(pattern);
                    } catch (IllegalArgumentException x) {
                        s.report(e, "Incorrect message pattern: " + x.getMessage());
                        return;
                    }
                    Holes holes = holes(pattern);
                    if (holes.unpaired()) {
                        s.report(e, "Unpaired ' in a message pattern: write '' for an apostrophe");
                        return;
                    }
                    if (args == null) return;
                    for (int k : holes.arguments()) {
                        if (k < args.size()) continue;
                        s.report(e, "No argument for the placeholder {" + k + "}");
                        return;
                    }
                    if (holes.nested()) return;
                    for (int k = 0; k < args.size(); k++)
                        if (!holes.arguments().contains(k))
                            s.report(
                                    args.get(k),
                                    "The message pattern has no placeholder {" + k + "} for this argument"
                            );
                }
            }.run();
        }

        /**
         * Reads a pattern that {@link MessageFormat} accepts.
         */
        private static Holes holes(String pattern) {
            Set<Integer> arguments = new TreeSet<>();
            boolean quoted = false, nested = false;
            int depth = 0, start = 0;
            for (int k = 0; k < pattern.length(); k++) {
                char c = pattern.charAt(k);
                if (c == '\'') {
                    if (k + 1 < pattern.length() && pattern.charAt(k + 1) == '\'') k++;
                    else quoted = !quoted;
                } else if (!quoted && c == '{') {
                    if (depth++ == 0) start = k + 1;
                    else nested = true;
                } else if (!quoted && c == '}' && depth > 0 && --depth == 0) {
                    String hole = pattern.substring(start, k);
                    int comma = hole.indexOf(',');
                    arguments.add(Integer.parseInt((comma < 0 ? hole : hole.substring(0, comma)).strip()));
                    nested |= comma >= 0 && hole.substring(comma + 1).strip().startsWith("choice");
                }
            }
            return new Holes(arguments, nested, quoted);
        }
    }

    static final class UnsupportedChronoFieldUnitCall extends Inspection {
        private static final LocalDateTime TIME = LocalDateTime.of(2000, 1, 1, 0, 0);
        /**
         * One of each class: what it supports does not depend on its value.
         */
        private static final Map<String, TemporalAccessor> SAMPLES = Map.ofEntries(
                Map.entry("java.time.DayOfWeek", DayOfWeek.MONDAY),
                Map.entry("java.time.Instant", Instant.EPOCH),
                Map.entry("java.time.LocalDate", LocalDate.EPOCH),
                Map.entry("java.time.LocalDateTime", TIME),
                Map.entry("java.time.LocalTime", LocalTime.NOON),
                Map.entry("java.time.Month", Month.JANUARY),
                Map.entry("java.time.MonthDay", MonthDay.of(1, 1)),
                Map.entry("java.time.OffsetDateTime", OffsetDateTime.of(TIME, ZoneOffset.UTC)),
                Map.entry("java.time.OffsetTime", OffsetTime.of(LocalTime.NOON, ZoneOffset.UTC)),
                Map.entry("java.time.Year", Year.of(2000)),
                Map.entry("java.time.YearMonth", YearMonth.of(2000, 1)),
                Map.entry("java.time.ZoneOffset", ZoneOffset.UTC),
                Map.entry("java.time.ZonedDateTime", ZonedDateTime.of(TIME, ZoneOffset.UTC))
        );

        UnsupportedChronoFieldUnitCall() {
            super(
                    "UnsupportedChronoFieldUnitCall",
                    "correctness",
                    Types.REQUIRED,
                    "`get`, `getLong`, `with`, `plus`, `minus` or `until` of a `java.time` class with a `ChronoField` "
                            + "or"
                            + " `ChronoUnit` it does not have, such as the year of a `LocalTime`, or `get` with a field"
                            + " that only `getLong` can read: they throw an exception."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    List<? extends ExpressionTree> args = m.getArguments();
                    ExpressionTree r = Scan.receiver(m);
                    if (r != null) {
                        switch (Scan.name(m)) {
                            case "get", "getLong" -> {
                                if (args.size() == 1) check(m, r, args.getFirst());
                            }
                            case "with" -> {
                                if (args.size() == 2) check(m, r, args.getFirst());
                            }
                            case "plus", "minus", "until" -> {
                                if (args.size() == 2) check(m, r, args.getLast());
                            }
                            default -> {
                            }
                        }
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, ExpressionTree r, ExpressionTree arg) {
                    if (!(s.element(Scan.strip(arg)) instanceof Element e)
                            || e.getKind() != ElementKind.ENUM_CONSTANT
                            || !(e.getEnclosingElement() instanceof TypeElement of)
                            || !(s.type(r) instanceof DeclaredType d)
                            || !(d.asElement() instanceof TypeElement type))
                        return;
                    TemporalAccessor sample = SAMPLES.get(type.getQualifiedName().toString());
                    if (sample == null) return;
                    String name = e.getSimpleName().toString();
                    boolean supported = switch (of.getQualifiedName().toString()) {
                        case "java.time.temporal.ChronoField" -> supports(sample, ChronoField.valueOf(name));
                        case "java.time.temporal.ChronoUnit" -> !(sample instanceof Temporal t)
                                || t.isSupported(ChronoUnit.valueOf(name));
                        default -> true;
                    };
                    if (!supported) {
                        s.report(arg, "'" + type.getSimpleName() + "' does not support '" + name + "'");
                    } else if (Scan.name(m).equals("get")
                            && of.getQualifiedName().contentEquals("java.time.temporal.ChronoField")
                            && !fits(sample, ChronoField.valueOf(name))) {
                        s.report(arg, "'" + name + "' does not fit in an 'int': 'getLong()' reads it");
                    }
                }

                private boolean supports(TemporalAccessor sample, ChronoField field) {
                    return sample.isSupported(field);
                }

                private boolean fits(TemporalAccessor sample, ChronoField field) {
                    try {
                        sample.get(field);
                        return true;
                    } catch (UnsupportedTemporalTypeException x) {
                        return false;
                    }
                }
            }.run();
        }
    }
}
