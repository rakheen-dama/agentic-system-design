package com.agenticsystemdesign.deepresearchagent.ledger;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** What was asked, which pages were fetched, and what came of each question. It is only ever added to. */
public interface Ledger {

    SavedPage save(Page page, List<String> sentences);

    Optional<SavedPage> page(int id);

    /** Writes down what a person asked, with the whole list. @return the report's number */
    int open(Asked asked, List<Question> list);

    /** Writes down what came of a question, all of it or nothing. After that, nothing can be added to it. */
    void close(int report, int question, Result result);

    Optional<Written> report(int id);

    /** A report as far as it is written. @param results by the question's number in the list, from 1 on */
    record Written(int id, Asked asked, List<Question> list, Map<Integer, Result> results) { }
}
