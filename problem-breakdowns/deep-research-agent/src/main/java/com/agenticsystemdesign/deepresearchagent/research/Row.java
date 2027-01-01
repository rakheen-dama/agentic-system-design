package com.agenticsystemdesign.deepresearchagent.research;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.sources.Reading;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The place of one page in the report on one question.
 *
 * @param search     the search that brought it: 1 or 2, or from 3 on the one for an older page
 * @param note       what the reader filled in; only if the page answers, and the same holds for its standing
 * @param because    the page that is the reason for the standing, if one is
 * @param askedAgain the newer pages of its house that were asked about it
 */
public record Row(SavedPage page, int search, Outcome outcome, Optional<Note> note,
                  List<AskedAgain> askedAgain, Optional<Standing> standing, Optional<SavedPage> because) {

    public Row {
        askedAgain = List.copyOf(askedAgain);
    }

    /** A page that answers, before anybody has judged it. */
    static Row answers(SavedPage page, int search, Note note) {
        return new Row(page, search, Outcome.ANSWERS, Optional.of(note), List.of(), Optional.empty(),
                Optional.empty());
    }

    static Row without(SavedPage page, int search, Outcome outcome) {
        return new Row(page, search, outcome, Optional.empty(), List.of(), Optional.empty(),
                Optional.empty());
    }

    Row with(List<AskedAgain> asked) {
        return new Row(page, search, outcome, note, asked, standing, because);
    }

    Row with(Standing standing, Optional<SavedPage> because) {
        return new Row(page, search, outcome, note, askedAgain, Optional.of(standing), because);
    }

    public boolean isAFinding() {
        return note.filter(Note::isAFinding).isPresent();
    }

    /** What was filled in, with the sentences themselves. */
    public Reading reading() {
        Note filled = note.orElseThrow();
        return new Reading(page.page(), filled.answer(), page.sentence(filled.says()),
                page.sentences(filled.how()), filled.found(), filled.sells(), takenBack().isPresent());
    }

    /**
     *  The page that takes the finding back: of the newer pages that speak of it at all, the newest decides.
     */
    public Optional<AskedAgain> takenBack() {
        return askedAgain.stream()
                .filter(asked -> asked.word() == Word.TAKEN_BACK || asked.word() == Word.STANDS)
                .max(Comparator.comparing(asked -> asked.newer().page().published()))
                .filter(asked -> asked.word() == Word.TAKEN_BACK);
    }
}
