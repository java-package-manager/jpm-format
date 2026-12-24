package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.LineDiff;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parts of files, for {@code --lines}, {@code --changed} and {@code --since}: what is formatted and reported in a file is only
 * what touches its lines.
 */
final class Lines {
    /**
     * The lines from {@code from} to {@code to}, counted from 1; none, between {@code to} and {@code from}, if {@code to} is
     * less.
     */
    record Range(int from, int to) {
        private boolean touches(int first, int last) {
            return from <= last && first <= to;
        }
    }

    private static final Pattern RANGE = Pattern.compile("(\\d{1,9})(?:[:-](\\d{1,9}))?");
    private static final Pattern HUNK = Pattern.compile("@@ -\\S+ \\+(\\d+)(?:,(\\d+))? @@.*");
    private static final Range ALL = new Range(1, Integer.MAX_VALUE);

    private Lines() {
    }

    /**
     * The value of {@code --lines}: {@code 3:8}, or {@code 5} for one line.
     */
    static Range parse(String value) {
        Matcher m = RANGE.matcher(value);
        if (!m.matches()) throw new FormatException("--lines takes a line or a range such as 3:8, not " + value);
        int from = Integer.parseInt(m.group(1)), to = m.group(2) == null ? from : Integer.parseInt(m.group(2));
        if (from < 1 || to < from)
            throw new FormatException("--lines takes a line or a range such as 3:8, not " + value);
        return new Range(from, to);
    }

    /**
     * The lines git has as changed or added below {@code root}, by file: since the last commit, or with {@code since} since the
     * current branch left that branch or commit. All lines of a file git does not know yet.
     */
    static Map<Path, List<Range>> changed(Path root, String since) {
        String base = since == null ? "HEAD" : git(root, "merge-base", "--end-of-options", since, "HEAD").strip();
        Map<Path, List<Range>> out = new LinkedHashMap<>();
        if (since == null
                && !git(root, "rev-parse", "--verify", "--quiet", "HEAD", "--").strip().matches("[0-9a-f]{40,64}"))
            base = null;
        if (base != null) {
            String diff = git(
                    root,
                    "-c",
                    "core.quotePath=false",
                    "diff",
                    "--no-color",
                    "--no-ext-diff",
                    "--no-textconv",
                    "--no-renames",
                    "--relative",
                    "--src-prefix=a/",
                    "--dst-prefix=b/",
                    "-U0",
                    base,
                    "--"
            );
            diff(root, diff, out);
        }
        String[] kinds = base == null ? new String[]{"--cached", "--others"} : new String[]{"--others"};
        for (String kind : kinds) {
            for (String f : git(root, "ls-files", kind, "--exclude-standard", "-z").split("\0")) {
                if (!f.isEmpty()) out.put(root.resolve(f).normalize(), List.of(ALL));
            }
        }
        return out;
    }

    /**
     * Adds the lines of the files on the new side of {@code diff}, which has no context lines.
     */
    static void diff(Path root, String diff, Map<Path, List<Range>> out) {
        List<Range> file = null;
        int left = 0;
        for (String l : diff.split("\n")) {
            if (left > 0) {
                left--;
                continue;
            }
            if (l.startsWith("+++ ")) {
                String name = l.substring(4).replaceFirst("\t$", "");
                file = name.startsWith("b/")
                        ? out.computeIfAbsent(root.resolve(name.substring(2)).normalize(), k -> new ArrayList<>())
                        : null;
                continue;
            }
            Matcher m = HUNK.matcher(l);
            if (!m.matches()) continue;
            int from = Integer.parseInt(m.group(1)), count = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
            String old = l.substring(l.indexOf('-') + 1, l.indexOf(' ', l.indexOf('-')));
            left = count + (old.contains(",") ? Integer.parseInt(old.substring(old.indexOf(',') + 1)) : 1);
            if (file != null && count > 0) file.add(new Range(from, from + count - 1));
        }
    }

    private static String git(Path root, String... args) {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", root.toString()));
        cmd.addAll(List.of(args));
        try {
            Path err = Files.createTempFile("jpm-format-git", ".txt");
            try {
                Process p = new ProcessBuilder(cmd).redirectError(err.toFile()).start();
                p.getOutputStream().close();
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (p.waitFor() != 0 && !args[0].equals("rev-parse")) {
                    throw new FormatException("git " + args[0] + " failed: " + Files.readString(err).strip());
                }
                return out;
            } finally {
                Files.deleteIfExists(err);
            }
        } catch (IOException e) {
            throw new FormatException("--changed and --since need git: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FormatException("interrupted");
        }
    }

    /**
     * {@code before} with those changes that make {@code after} of it that touch {@code lines}. Changes next to each other
     * that only together keep the code, as when a brace moves past a line that stays, are made together.
     */
    static String apply(String before, String after, List<Range> lines) {
        List<LineDiff.Hunk> hunks = LineDiff.hunks(before, after);
        StringBuilder out = new StringBuilder();
        int copied = 0;
        Source src = new Source("lines.txt", before);
        for (int i = 0; i < hunks.size(); i++) {
            int end = together(before, hunks, i);
            boolean touched = false;
            for (int k = i; k < end; k++) touched |= touches(src, hunks.get(k).start(), hunks.get(k).end(), lines);
            for (int k = i; k < end && touched; k++) {
                out.append(before, copied, hunks.get(k).start()).append(hunks.get(k).replacement());
                copied = hunks.get(k).end();
            }
            i = end - 1;
        }
        return out.append(before, copied, before.length()).toString();
    }

    private static int together(String before, List<LineDiff.Hunk> hunks, int i) {
        StringBuilder was = new StringBuilder(), is = new StringBuilder();
        for (int k = i; k < hunks.size(); k++) {
            if (k > i) {
                String between = code(before.substring(hunks.get(k - 1).end(), hunks.get(k).start()));
                was.append(between);
                is.append(between);
            }
            was.append(code(before.substring(hunks.get(k).start(), hunks.get(k).end())));
            is.append(code(hunks.get(k).replacement()));
            if (was.compareTo(is) == 0) return k + 1;
        }
        return i + 1;
    }

    private static String code(String s) {
        return s.replaceAll("\\s+", "");
    }

    private static boolean touches(Source src, int start, int end, List<Range> lines) {
        int first = src.line(start), last = end > start ? src.line(end - 1) : first;
        return lines.stream().anyMatch(r -> r.touches(first, last));
    }

    /**
     * The findings that touch {@code lines}, and those that are about the file as a whole or say that it is broken.
     */
    static List<Finding> only(List<Finding> all, List<Range> lines) {
        return all.stream()
                .filter(f -> f.category().equals("internal")
                        || f.category().equals("syntax")
                        || lines.stream().anyMatch(r -> r.touches(
                                f.line(),
                                Math.max(f.line(), f.endColumn() == 1 ? f.endLine() - 1 : f.endLine())
                        )))
                .toList();
    }
}
