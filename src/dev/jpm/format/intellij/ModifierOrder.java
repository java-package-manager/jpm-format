package dev.jpm.format.intellij;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The modifiers in the order the Java Language Specification recommends: {@code public static final}, not
 * {@code final static public}. Annotations between them stay where they are. A part of the {@code jpm} style only.
 */
public final class ModifierOrder implements IntelliJRule {
    public static final String ID = "ModifierOrder";

    private static final List<String> ORDER = List.of(
            "public",
            "protected",
            "private",
            "abstract",
            "default",
            "static",
            "sealed",
            "non-sealed",
            "final",
            "transient",
            "volatile",
            "synchronized",
            "native",
            "strictfp");
    private static final Pattern MODIFIER = Pattern.compile("non-sealed|[a-z]+");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean ownStyle() {
        return true;
    }

    @Override
    public boolean intellijStyle() {
        return false;
    }

    @Override
    public String format(Context ctx) {
        String src = ctx.source();
        List<Fix.Edit> edits = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitModifiers(ModifiersTree m, Void v) {
                if (m.getFlags().size() > 1 && ctx.start(m) >= 0) order(ctx, m, src, edits);
                return super.visitModifiers(m, v);
            }
        }.scan(ctx.tree(), null);
        return edits.isEmpty() ? src : Fix.apply(src, edits);
    }

    private static void order(Context ctx, ModifiersTree m, String src, List<Fix.Edit> edits) {
        List<int[]> at = new ArrayList<>();
        int from = ctx.start(m);
        for (AnnotationTree a : m.getAnnotations()) {
            if (ctx.start(a) < from) return;
            find(src, from, ctx.start(a), at);
            from = ctx.end(a);
        }
        find(src, from, ctx.end(m), at);
        if (src.substring(ctx.start(m), ctx.end(m)).contains("/*")
                || src.substring(ctx.start(m), ctx.end(m)).contains("//"))
            return;
        List<String> now = at.stream().map(p -> src.substring(p[0], p[1])).toList();
        if (!ORDER.containsAll(now)) return;
        List<String> sorted = now.stream()
                .sorted((a, b) -> ORDER.indexOf(a) - ORDER.indexOf(b))
                .toList();
        for (int k = 0; k < at.size(); k++) {
            if (!now.get(k).equals(sorted.get(k))) edits.add(new Fix.Edit(at.get(k)[0], at.get(k)[1], sorted.get(k)));
        }
    }

    private static void find(String src, int from, int to, List<int[]> out) {
        Matcher m = MODIFIER.matcher(src).region(from, Math.max(from, to));
        while (m.find()) out.add(new int[] {m.start(), m.end()});
    }
}
