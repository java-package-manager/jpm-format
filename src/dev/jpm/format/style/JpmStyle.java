package dev.jpm.format.style;

import dev.jpm.format.api.Rules;

/**
 * The rules of the {@code jpm} style before and after its layout engine ({@code JavaFormat}), in the order they run in.
 */
public final class JpmStyle {
    private JpmStyle() {
    }

    public static void register(Rules rules) {
        rules.addBefore("JavaFormat", new ModifierOrder());
        rules.addAfter("JavaFormat", new EmptyBodies());
        rules.addAfter(EmptyBodies.ID, new MemberBlankLines());
        rules.addAfter(MemberBlankLines.ID, new KeepBlankLines());
        rules.addAfter(KeepBlankLines.ID, new JavadocLayout());
        rules.addAfter(JavadocLayout.ID, new LineCommentSpacing());
        rules.addAfter(LineCommentSpacing.ID, new ImportBlankLines());
    }
}
