package dev.jpm.format.inspections;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.Fix;
import dev.jpm.format.nullness.Constants;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A number or string where one of some named constants is asked for.
 */
final class MagicConstant extends Inspection {
    private static final String ANNOTATION = "org.intellij.lang.annotations.MagicConstant";

    /**
     * What the JDK's parameters take: the parameters, as method, number of parameters and index, and after {@code =} the class
     * of the constants and their names, or {@code *} for all; {@code |} in front if they can be combined.
     */
    private static final String JDK = """
            java.util.Calendar: get/1#0 set/2#0 add/2#0 roll/2#0 clear/1#0 isSet/1#0 getActualMaximum/1#0 getActualMinimum/1#0 \
            getMaximum/1#0 getMinimum/1#0 getGreatestMinimum/1#0 getLeastMaximum/1#0 getDisplayName/3#0 getDisplayNames/3#0 \
            = java.util.Calendar ERA YEAR MONTH WEEK_OF_YEAR WEEK_OF_MONTH DATE DAY_OF_MONTH DAY_OF_YEAR DAY_OF_WEEK \
            DAY_OF_WEEK_IN_MONTH AM_PM HOUR HOUR_OF_DAY MINUTE SECOND MILLISECOND ZONE_OFFSET DST_OFFSET
            java.util.Calendar: set/3#1 set/5#1 set/6#1 = java.util.Calendar JANUARY FEBRUARY MARCH APRIL MAY JUNE JULY AUGUST \
            SEPTEMBER OCTOBER NOVEMBER DECEMBER UNDECIMBER
            java.util.GregorianCalendar: <init>/3#1 <init>/5#1 <init>/6#1 = java.util.Calendar JANUARY FEBRUARY MARCH APRIL MAY JUNE \
            JULY AUGUST SEPTEMBER OCTOBER NOVEMBER DECEMBER UNDECIMBER
            java.util.Calendar: setFirstDayOfWeek/1#0 setWeekDate/3#2 = java.util.Calendar SUNDAY MONDAY TUESDAY WEDNESDAY THURSDAY \
            FRIDAY SATURDAY
            java.util.regex.Pattern: compile/2#1 = |java.util.regex.Pattern *
            java.util.zip.ZipEntry: setMethod/1#0 = java.util.zip.ZipEntry STORED DEFLATED
            java.util.Spliterators: spliterator/2#1 spliteratorUnknownSize/2#1 = |java.util.Spliterator *
            java.nio.channels.SelectableChannel: register/2#1 register/3#1 = |java.nio.channels.SelectionKey *
            java.nio.channels.SelectionKey: interestOps/1#0 = |java.nio.channels.SelectionKey *
            java.sql.Connection: prepareStatement/2#1 = java.sql.Statement RETURN_GENERATED_KEYS NO_GENERATED_KEYS
            java.sql.Statement: execute/2#1 executeUpdate/2#1 = java.sql.Statement RETURN_GENERATED_KEYS NO_GENERATED_KEYS
            java.sql.Connection: prepareStatement/3#1 prepareStatement/4#1 createStatement/2#0 createStatement/3#0 \
            = java.sql.ResultSet TYPE_FORWARD_ONLY TYPE_SCROLL_INSENSITIVE TYPE_SCROLL_SENSITIVE
            java.sql.Connection: prepareStatement/3#2 prepareStatement/4#2 createStatement/2#1 createStatement/3#1 \
            = java.sql.ResultSet CONCUR_READ_ONLY CONCUR_UPDATABLE
            java.sql.Connection: prepareStatement/4#3 createStatement/3#2 = java.sql.ResultSet HOLD_CURSORS_OVER_COMMIT \
            CLOSE_CURSORS_AT_COMMIT
            java.sql.Connection: setTransactionIsolation/1#0 = java.sql.Connection TRANSACTION_NONE TRANSACTION_READ_UNCOMMITTED \
            TRANSACTION_READ_COMMITTED TRANSACTION_REPEATABLE_READ TRANSACTION_SERIALIZABLE
            java.awt.Font: <init>/3#1 deriveFont/1#0 deriveFont/2#0 = |java.awt.Font PLAIN BOLD ITALIC
            java.awt.Cursor: <init>/1#0 = java.awt.Cursor *
            java.awt.FlowLayout: <init>/1#0 <init>/3#0 setAlignment/1#0 = java.awt.FlowLayout LEFT CENTER RIGHT LEADING TRAILING
            javax.swing.BoxLayout: <init>/2#1 = javax.swing.BoxLayout X_AXIS Y_AXIS LINE_AXIS PAGE_AXIS
            javax.swing.JFrame: setDefaultCloseOperation/1#0 = javax.swing.WindowConstants *
            javax.swing.JOptionPane: showMessageDialog/4#3 showMessageDialog/5#3 showConfirmDialog/5#4 showConfirmDialog/6#4 \
            showInputDialog/4#3 showInputDialog/7#3 showOptionDialog/8#4 = javax.swing.JOptionPane INFORMATION_MESSAGE \
            WARNING_MESSAGE ERROR_MESSAGE QUESTION_MESSAGE PLAIN_MESSAGE
            javax.swing.JOptionPane: showConfirmDialog/4#3 showConfirmDialog/5#3 showConfirmDialog/6#3 showOptionDialog/8#3 \
            = javax.swing.JOptionPane DEFAULT_OPTION YES_NO_OPTION YES_NO_CANCEL_OPTION OK_CANCEL_OPTION
            """;

    /**
     * Where a parameter's constants are: {@code owner} is their class, {@code names} is empty for all of them.
     */
    private record Listed(String owner, List<String> names, boolean flags) {
    }

    private static final Map<String, Listed> PARAMETERS = parameters();
    private static final Set<String> METHODS = PARAMETERS.keySet().stream()
            .map(k -> k.substring(k.lastIndexOf('.') + 1, k.indexOf('/')))
            .collect(Collectors.toUnmodifiableSet());

    /**
     * What is allowed: {@code named} are the constants, as far as they are known, {@code values} the values of all. {@code all}
     * if a constant of the same class that is not among them is a mistake too.
     */
    private record Allowed(List<VariableElement> named, Set<Object> values, boolean flags, boolean all) {
        private boolean allows(Object value) {
            if (!flags || !(value instanceof Long n)) return values.contains(value);
            long known = 0;
            for (Object v : values)
                if (v instanceof Long flag) known |= flag;
            return n == 0 || n == -1 || (n & ~known) == 0;
        }
    }

    MagicConstant() {
        super(
                "MagicConstant",
                "correctness",
                Types.REQUIRED,
                "A number or string written out where one of some constants is asked for: `calendar.get(2)` for"
                        + " `calendar.get(Calendar.MONTH)`, or one that is none of them (`Pattern.compile(regex, "
                        + "1024)`). Which they"
                        + " are is known for parameters of the JDK, such as those of `Calendar`, `Pattern`, `java.sql` "
                        + "and Swing, and"
                        + " elsewhere from JetBrains' `@MagicConstant`. `0` and `-1` are fine where constants are "
                        + "combined. The fix"
                        + " writes the constant, if its class is imported."
        );
    }

    private static Map<String, Listed> parameters() {
        Map<String, Listed> out = new HashMap<>();
        for (String line : JDK.lines().toList()) {
            int colon = line.indexOf(": "), equals = line.indexOf(" = ");
            List<String> constants = List.of(line.substring(equals + 3).split(" "));
            boolean flags = constants.getFirst().startsWith("|");
            List<String> names = constants.subList(1, constants.size());
            Listed listed = new Listed(
                    constants.getFirst().substring(flags ? 1 : 0),
                    names.equals(List.of("*")) ? List.of() : names,
                    flags
            );
            for (String p : line.substring(colon + 2, equals).split(" "))
                out.put(line.substring(0, colon) + "." + p, listed);
        }
        return out;
    }

    @Override
    protected void run(Scan s) {
        Map<Element, Allowed> known = new HashMap<>();
        new Annotations.Values(s) {
            @Override
            void value(ExpressionTree e, Element target, TypeMirror type) {
                if (!type.getKind().isPrimitive() && !type.toString().endsWith("String")) return;
                Allowed allowed = known.containsKey(target) ? known.get(target) : allowed(s, target);
                known.put(target, allowed);
                if (allowed != null && !allowed.values().isEmpty()) check(s, e, allowed);
            }
        }.run();
    }

    private static void check(Scan s, ExpressionTree expression, Allowed allowed) {
        ExpressionTree e = Scan.strip(expression);
        if (allowed.flags() && e instanceof BinaryTree b && b.getKind() == Tree.Kind.OR) {
            check(s, b.getLeftOperand(), allowed);
            check(s, b.getRightOperand(), allowed);
            return;
        }
        Object value = Constants.of(s.types(), e);
        if (value == null) return;
        if (!allowed.allows(value)) {
            s.report(e, oneOf(allowed));
        } else if (isLiteral(e)) {
            if (allowed.flags() && value instanceof Long n && (n == 0 || n == -1)) return;
            List<VariableElement> same = allowed.named().stream()
                    .filter(c -> value.equals(Constants.plain(c.getConstantValue())))
                    .toList();
            if (same.isEmpty()) {
                if (!allowed.named().isEmpty()) s.report(e, oneOf(allowed));
                return;
            }
            String names = same.stream().map(MagicConstant::name).collect(Collectors.joining(" or "));
            Fix fix = same.size() == 1 && isImported(s, same.getFirst()) ? s.replace("Write " + names, e, names) : null;
            s.report(e, "'" + s.text(e) + "' should be " + names, fix);
        } else if (allowed.all()
                && (e instanceof IdentifierTree || e instanceof MemberSelectTree)
                && s.element(e) instanceof VariableElement c
                && c.getEnclosingElement().equals(allowed.named().getFirst().getEnclosingElement())
                && !allowed.named().contains(c)) {
            s.report(e, oneOf(allowed));
        }
    }

    private static boolean isLiteral(ExpressionTree e) {
        return e instanceof LiteralTree
                || e instanceof UnaryTree u && Scan.strip(u.getExpression()) instanceof LiteralTree;
    }

    private static String oneOf(Allowed allowed) {
        List<String> names = allowed.named().isEmpty()
                ? allowed.values().stream().map(Object::toString).sorted().toList()
                : allowed.named().stream().map(MagicConstant::name).toList();
        return "Should be one of " + String.join(", ", names.size() > 6 ? names.subList(0, 5) : names)
                + (names.size() > 6 ? " and " + (names.size() - 5) + " others" : "")
                + (allowed.flags() ? ", or some of them combined" : "");
    }

    private static String name(VariableElement constant) {
        return constant.getEnclosingElement().getSimpleName() + "." + constant.getSimpleName();
    }

    private static boolean isImported(Scan s, VariableElement constant) {
        String owner = constant.getEnclosingElement().toString();
        String all = owner.substring(0, owner.lastIndexOf('.') + 1) + "*";
        for (ImportTree i : s.root().getImports()) {
            String name = i.getQualifiedIdentifier().toString();
            if (!i.isStatic() && (name.equals(owner) || name.equals(all))) return true;
        }
        return false;
    }

    /**
     * What may go to {@code target}, or null if anything may.
     */
    private static Allowed allowed(Scan s, Element target) {
        for (AnnotationMirror a : target.getAnnotationMirrors())
            if (NullAnnotations.qualified(a).equals(ANNOTATION)) return annotated(s, target, a);
        if (target.getKind() != ElementKind.PARAMETER
                || !(target.getEnclosingElement() instanceof ExecutableElement m)
                || !METHODS.contains(m.getSimpleName().toString()))
            return null;
        List<ExecutableElement> methods = new ArrayList<>(List.of(m));
        methods.addAll(Contracts.overridden(s.types(), m));
        String at = "." + m.getSimpleName() + "/" + m.getParameters().size() + "#" + m.getParameters().indexOf(target);
        for (ExecutableElement x : methods) {
            Listed listed = PARAMETERS.get(x.getEnclosingElement() + at);
            TypeElement owner = listed == null ? null : s.elementUtils().getTypeElement(listed.owner());
            if (owner == null || !target.asType().toString().equals("int")) continue;
            List<VariableElement> named = constants(owner);
            if (!listed.names().isEmpty()) named.removeIf(c -> !listed.names().contains(c.getSimpleName().toString()));
            return new Allowed(named, values(named), listed.flags(), !listed.names().isEmpty());
        }
        return null;
    }

    private static Allowed annotated(Scan s, Element target, AnnotationMirror a) {
        for (String key : List.of("valuesFromClass", "flagsFromClass")) {
            if (NullAnnotations.value(a, key) instanceof DeclaredType d && d.asElement() instanceof TypeElement owner) {
                List<VariableElement> named = constants(owner);
                return new Allowed(named, values(named), key.startsWith("flags"), false);
            }
        }
        for (String key : List.of("intValues", "stringValues", "flags")) {
            if (!(NullAnnotations.value(a, key) instanceof List<?> written) || written.isEmpty()) continue;
            List<VariableElement> named = new ArrayList<>();
            Set<Object> values = new LinkedHashSet<>();
            for (Object o : written) {
                if (!(o instanceof AnnotationValue v)) continue;
                values.add(Constants.plain(v.getValue()));
                TreePath path = s.types().trees().getPath(target, a, v);
                if (path != null && s.element(path) instanceof VariableElement c) named.add(c);
            }
            return new Allowed(named.size() == values.size() ? named : List.of(), values, key.equals("flags"), false);
        }
        return null;
    }

    private static List<VariableElement> constants(TypeElement owner) {
        return new ArrayList<>(ElementFilter.fieldsIn(owner.getEnclosedElements())
                .stream()
                .filter(
                        c -> c.getModifiers().contains(Modifier.PUBLIC) && Constants.plain(c.getConstantValue()) != null
                )
                .toList());
    }

    private static Set<Object> values(List<VariableElement> constants) {
        return constants.stream().map(c -> Constants.plain(c.getConstantValue())).collect(Collectors.toSet());
    }
}
