package dev.jpm.format.rules;

import dev.jpm.format.api.Rules;
import dev.jpm.format.inspections.Inspection;
import dev.jpm.format.inspections.Inspections;
import dev.jpm.format.inspections.ProjectWide;
import dev.jpm.format.style.JpmStyle;

import java.util.Locale;
import java.util.Set;

/**
 * The built-in rules, compiled into jpm-format. Formatters run in this order: license header, unused imports,
 * redundant modifiers, import order, the layout itself, then the rest of the style.
 */
public final class Builtins {
    /**
     * The built-in lint rules whose ids are not also the names of IntelliJ inspections, so that an unused
     * {@code @SuppressWarnings} or {@code //noinspection} of them is certain to be unused.
     */
    public static final Set<String> OWN = Set.of(
            "NonJavadocComment",
            "BareJavadocUrl",
            "TrailingComma",
            "FullyQualifiedNameCanBeImported",
            "DeprecatedWithoutJavadoc",
            "DuplicateKey",
            "JsonComment",
            "NullnessAnnotations",
            "MissingSinceTag",
            ObsoleteApiUsage.ID,
            Nullability.ID,
            MissingContract.ID,
            MissingUnmodifiable.ID
    );

    /**
     * The rules the engine runs over every file of the project at once ({@code ProjectRules}), not file by file.
     */
    public static final Set<String> PROJECT = Set.of(
            WeakerAccess.ID,
            UnusedDeclaration.ID,
            ProjectWide.SAME_PARAMETER_VALUE,
            ProjectWide.UNUSED_RETURN_VALUE,
            ProjectWide.EMPTY_METHOD
    );

    static final String DOCS = "https://github.com/java-package-manager/jpm-format/blob/main/docs/rules.md#";

    private Builtins() {
    }

    public static void register(Rules rules) {
        rules.add(new LicenseHeader());
        rules.add(new UnusedImport());
        rules.add(new UnnecessaryModifier());
        rules.add(new ImportOrder());
        rules.add(new JavaFormat());
        JpmStyle.register(rules);

        rules.add(new MissingOverrideAnnotation());
        rules.add(new NonJavadocComment());
        rules.add(new TodoComment());
        rules.add(new BareJavadocUrl());
        rules.add(new StringEquality());
        rules.add(new SequencedCollectionMethodCanBeUsed());
        rules.add(new MathClampMigration());
        rules.add(new TrailingComma());
        rules.add(new DuplicateKey());
        rules.add(new JsonComment());
        rules.add(new LocalCanBeFinal());
        rules.add(new UnnecessaryFullyQualifiedName());
        rules.add(new FullyQualifiedNameCanBeImported());
        rules.add(new OnDemandImport());
        rules.add(new PointlessBooleanExpression());
        rules.add(new EmptyCatchBlock());
        rules.add(new Deprecation());
        rules.add(new ObsoleteApiUsage());
        rules.add(new SameReturnValue());
        rules.add(new RedundantSuppression());
        rules.add(new UnusedLocalVariable());
        rules.add(new UnusedParameter());
        rules.add(new UnusedAssignment());
        rules.add(new UnusedPrivateMember());
        rules.add(new EqualsAndHashcode());
        rules.add(new DeprecatedWithoutJavadoc());
        rules.add(new MissingSinceTag());
        rules.add(new ClassCanBeRecord());
        rules.add(new AutoCloseableResource());
        rules.add(new MissingSerialAnnotation());
        rules.add(new NullnessAnnotations());
        rules.add(new Nullability());
        rules.add(new MissingContract());
        rules.add(new MissingUnmodifiable());
        rules.add(new WeakerAccess());
        rules.add(new UnusedDeclaration());
        for (Inspection i : Inspections.all()) rules.add(i);
    }

    static String docs(String id) {
        return DOCS + id.toLowerCase(Locale.ROOT);
    }
}
