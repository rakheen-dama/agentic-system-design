package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.ledger.Ledger;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/** A ledger in memory, for tests in which the database isn't the point. */
public final class NotebookLedger implements Ledger {

    private final List<SavedPage> pages = new ArrayList<>();
    private final List<Written> reports = new ArrayList<>();

    @Override
    public synchronized SavedPage save(Page page, List<String> sentences) {
        pages.add(new SavedPage(pages.size() + 1, page, sentences));
        return pages.getLast();
    }

    @Override
    public synchronized Optional<SavedPage> page(int id) {
        return pages.stream().filter(page -> page.id() == id).findFirst();
    }

    @Override
    public synchronized int open(Asked asked, List<Question> list) {
        reports.add(new Written(reports.size() + 1, asked, list, new TreeMap<>()));
        return reports.size();
    }

    @Override
    public synchronized void close(int report, int question, Result result) {
        reports.get(report - 1).results().put(question, result);
    }

    @Override
    public synchronized Optional<Written> report(int id) {
        return reports.stream().filter(report -> report.id() == id).findFirst()
                .map(r -> new Written(r.id(), r.asked(), r.list(), new TreeMap<>(r.results())));
    }
}
