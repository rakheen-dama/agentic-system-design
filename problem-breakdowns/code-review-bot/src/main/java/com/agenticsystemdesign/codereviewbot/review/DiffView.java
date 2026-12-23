package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.gateway.TokenEstimator;
import com.agenticsystemdesign.codereviewbot.snapshot.Lines;
import com.agenticsystemdesign.codereviewbot.snapshot.PinnedSnapshot.ChangedFile;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pull request's diff with every line numbered, because models miscount: a finding has to name a line, so each one
 * carries its number. A diff too big for the prompt is cut at a file, and the files left out are named, as are those whose
 * diff has no lines to show.
 */
record DiffView(String text, List<Line> lines, List<String> leftOut) {

    record Line(Side side, String path, int number) { }

    private static final Pattern HUNK = Pattern.compile("@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*");

    static DiffView of(List<ChangedFile> files, int maxTokens) {
        var text = new StringBuilder();
        List<Line> lines = new ArrayList<>();
        List<String> leftOut = new ArrayList<>();
        for (ChangedFile file : files) {
            List<Line> own = new ArrayList<>();
            String shown = one(file, own);
            boolean binary = file.patch().lines().anyMatch(line -> line.startsWith("Binary files "));
            if (binary || TokenEstimator.estimate(text + shown) > maxTokens) {
                leftOut.add(file.path());
            } else {
                text.append(shown);
                lines.addAll(own);
            }
        }
        return new DiffView(text.toString(), lines, leftOut);
    }

    private static String one(ChangedFile file, List<Line> lines) {
        var out = new StringBuilder(file.change() + " " + file.path() + "\n");
        int base = 0;
        int head = 0;
        for (String line : Lines.of(file.patch())) {
            Matcher hunk = HUNK.matcher(line);
            if (hunk.matches()) {
                base = Integer.parseInt(hunk.group(1));
                head = Integer.parseInt(hunk.group(2));
                out.append("  ...\n");
            } else if (head + base > 0 && !line.isEmpty()) {
                String code = line.substring(1);
                switch (line.charAt(0)) {
                    case '+' -> {
                        lines.add(new Line(Side.HEAD, file.path(), head));
                        out.append("%5d| + %s\n".formatted(head++, code));
                    }
                    case '-' -> {
                        base++;
                        out.append("  old| - %s\n".formatted(code));
                    }
                    case ' ' -> {
                        lines.add(new Line(Side.HEAD, file.path(), head));
                        base++;
                        out.append("%5d|   %s\n".formatted(head++, code));
                    }
                    default -> { }   // "\ No newline at end of file"
                }
            }
        }
        return out.toString();
    }
}
