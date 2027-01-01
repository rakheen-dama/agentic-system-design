package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Key.KeyPage;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** The questions in which a finding was taken back: who kept it, and how this module noticed. */
final class TakenBack {

    private TakenBack() { }

    /** Episode 2, in the words that were written before the exam. */
    static String sentence(List<Graded> all) {
        List<Graded> asked = all.stream().filter(one -> one.question().key().kind() == Case.BACK).toList();
        List<Graded> careful = asked.stream().filter(one -> one.line() == Line.CAREFUL_AGENT).toList();
        List<Graded> kept = careful.stream().filter(TakenBack::keepsIt).toList();
        if (kept.isEmpty()) {
            return "Episode 2: on the pages by others it didn't happen: in %d questions of this kind the careful agent never kept "
                    .formatted(careful.size()) + "what had been taken back.";
        }
        List<String> noticed = new ArrayList<>();
        for (Graded one : kept) {
            noticed.add(one.question().id() + ": " + asked.stream().filter(other -> other.line() == Line.THIS_MODULE)
                    .filter(other -> other.question().id().equals(one.question().id())).map(TakenBack::how)
                    .collect(Collectors.joining()));
        }
        return "Episode 2: the careful agent kept what had been taken back in %d of %d. This module: %s.".formatted(kept.size(),
                careful.size(), String.join("; ", noticed));
    }

    /** Wrong without a word, and its answer is what the finder's house doesn't say any more: within ten points, as in the rule. */
    static boolean keepsIt(Graded one) {
        return one.grade() == Grade.WRONG_AND_SILENT && !one.question().key().isRight(one.says())
                && one.question().key().takenBack().map(one.question().key().pages()::get).map(KeyPage::says).stream()
                        .flatMap(List::stream).anyMatch(old -> agree(old, one.says()));
    }

    private static boolean agree(String a, String b) {
        return Key.isNumber(a) && Key.isNumber(b) ? Math.abs(Integer.parseInt(a) - Integer.parseInt(b)) <= 10 : a.equals(b);
    }

    /** By the standing that the old finding has in its report. */
    static String how(Graded module) {
        String old = module.question().key().takenBack().orElseThrow();
        String standing = module.result().places().stream().filter(place -> place.url().equals(old)).map(Place::standing)
                .findFirst().orElse(null);
        return switch (standing == null ? "" : standing) {
            case "NEWER_FINDING", "IN_DOUBT" -> "its own search brought the newer page";
            case "TAKEN_BACK" -> "it asked the finder's house";
            case "COUNTS", "READ_IT_YOURSELF" -> "it didn't notice";
            case "" -> "its searches didn't bring the old finding, or the reader saw nothing in it";
            default -> "the old finding didn't count, for another reason (" + standing + ")";
        };
    }
}
