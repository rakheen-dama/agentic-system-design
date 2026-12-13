package com.agenticsystemdesign.rag.evals;

import java.util.Map;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /evals/retrieval}: the strategy table for the current index, also written to build/evals/. */
@RestController
class EvalController {

    private final RetrievalEval eval;

    EvalController(RetrievalEval eval) {
        this.eval = eval;
    }

    @PostMapping(value = "/evals/retrieval", produces = "text/markdown")
    String retrieval() {
        RetrievalEval.Report report = eval.run(Strategy.standard());
        eval.write(report);
        return report.markdown();
    }

    @PostMapping(value = "/evals/retrieval", produces = "application/json")
    Map<String, Object> retrievalJson() {
        RetrievalEval.Report report = eval.run(Strategy.standard());
        return Map.of("file", eval.write(report).toString(), "report", report);
    }
}
