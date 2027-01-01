package com.agenticsystemdesign.deepresearchagent.research;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.util.List;
import java.util.Optional;

/**
 * The place of one page in the report on one question.
 *
 * @param search   the search that brought it: 1 or 2, or from 3 on the one for an older page
 * @param note     what the reader filled in; only if the page answers, and the same holds for its standing
 * @param because  the page that is the reason for the standing, if one is
 * @param askedAgain the newer pages of its house that were asked about it
 */
public record Row(SavedPage page, int search, Outcome outcome, Optional<Note> note, Optional<Standing> standing,
                  Optional<SavedPage> because, List<AskedAgain> askedAgain) {

    public Row {
        askedAgain = List.copyOf(askedAgain);
    }
}
