package com.agenticsystemdesign.reflection.web;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.gateway.ModelException;
import com.agenticsystemdesign.reflection.lab.DraftLab;
import com.agenticsystemdesign.reflection.lab.DraftSet;
import com.agenticsystemdesign.reflection.lab.DraftSet.Draft;
import com.agenticsystemdesign.reflection.lab.TrapGrader;
import com.agenticsystemdesign.reflection.loop.ReflectionLoop;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.naive.OpenLoop;
import com.agenticsystemdesign.reflection.run.LimitException;
import com.agenticsystemdesign.reflection.run.Runs;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class ReflectionController {

    enum Strategy { REFLECT, OPEN_LOOP }

    /** @param startDraftId a labelled draft to start from, or null to have the first draft written */
    record NoticeRequest(String briefId, Strategy strategy, String startDraftId) { }

    /** @param traps the planted mistakes in each version, in order; null if it didn't start from a labelled draft */
    record NoticeResponse(RunReport run, List<Set<Criterion>> traps) { }

    private final Briefs briefs;
    private final DraftSet drafts;
    private final Runs runs;
    private final ReflectionLoop loop;
    private final OpenLoop openLoop;
    private final DraftLab lab;
    private final TrapGrader traps;

    ReflectionController(Briefs briefs, DraftSet drafts, Runs runs, ReflectionLoop loop, OpenLoop openLoop,
                         DraftLab lab, TrapGrader traps) {
        this.briefs = briefs;
        this.drafts = drafts;
        this.runs = runs;
        this.loop = loop;
        this.openLoop = openLoop;
        this.lab = lab;
        this.traps = traps;
    }

    @PostMapping("/notices")
    NoticeResponse notice(@RequestBody NoticeRequest request) {
        Brief brief = brief(request.briefId());
        Draft start = request.startDraftId() == null ? null : draft(request.startDraftId());
        if (request.strategy() == null || start != null && !start.brief().equals(brief.id())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, request.strategy() == null
                    ? "strategy must be REFLECT or OPEN_LOOP" : "draft " + start.id() + " is for " + start.brief());
        }
        String text = start == null ? null : start.text();
        RunReport report = request.strategy() == Strategy.REFLECT ? loop.run(runs.start(), brief, text)
                : openLoop.run(runs.start(), brief, text);
        return new NoticeResponse(report, start == null ? null
                : report.versions().stream().map(v -> traps.hits(brief.id(), v.text())).toList());
    }

    @PostMapping("/lab/critics/{draftId}")
    DraftLab.CriticsReport critics(@PathVariable String draftId) {
        Draft draft = draft(draftId);
        return lab.critics(brief(draft.brief()), draft);
    }

    @PostMapping("/lab/revisions/{draftId}")
    DraftLab.RevisionReport revision(@PathVariable String draftId) {
        Draft draft = draft(draftId);
        return lab.revise(brief(draft.brief()), draft);
    }

    private Brief brief(String id) {
        return found(briefs.find(id), "brief " + id);
    }

    private Draft draft(String id) {
        return found(drafts.find(id), "draft " + id);
    }

    private static <T> T found(Optional<T> thing, String name) {
        return thing.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no " + name));
    }

    /** Only before there is a version to return: the loop turns later refusals and failures into a stop reason. */
    @ExceptionHandler({LimitException.class, ModelException.class})
    ProblemDetail noNotice(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
