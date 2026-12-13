package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Expected;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The review queue: queue a sample, list it, record a verdict; a confirmed failure becomes a case. */
@RestController
class ReviewController {

    private final ReviewQueue queue;
    private final Promotion promotion;
    private final EvalsProperties props;

    ReviewController(ReviewQueue queue, Promotion promotion, EvalsProperties props) {
        this.queue = queue;
        this.promotion = promotion;
        this.props = props;
    }

    record ReviewRequest(ReviewQueue.Verdict verdict, String reviewer, String note, Expected expected,
                         Category category) { }

    @PostMapping("/review/sample")
    ReviewQueue.Sample sample(@RequestParam(required = false) String experiment,
                              @RequestParam(defaultValue = "1") long seed,
                              @RequestParam(required = false) Integer percent) {
        return queue.sample(experiment, seed, percent == null ? props.online().randomReviewPercent() : percent);
    }

    @GetMapping("/review/items")
    List<ReviewQueue.Item> items(@RequestParam(required = false) String status) {
        return queue.items(status);
    }

    @PostMapping("/review/items/{id}")
    ReviewQueue.Item review(@PathVariable long id, @RequestBody ReviewRequest r) {
        if (r.verdict() == null) {
            throw new IllegalArgumentException("verdict must be CONFIRMED_FAILURE or OK");
        }
        if (r.verdict() == ReviewQueue.Verdict.OK) {
            return queue.reviewOk(id, r.reviewer(), r.note());
        }
        promotion.confirmFailure(id, r.reviewer(), r.note(), r.expected(), r.category());
        return queue.item(id);
    }
}
