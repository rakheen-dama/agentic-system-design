package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.Expected;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The review queue. {@code POST /review/sample?experiment=&seed=&percent=} queues a sample;
 * {@code GET /review/items?status=} lists the queue; {@code POST /review/items/{id}} records a verdict:
 * {@code {verdict: CONFIRMED_FAILURE|OK, reviewer, note, expected?, category?}}. A confirmed failure becomes an eval
 * case ({@link Promotion}).
 */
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

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Map<String, String> conflict(IllegalStateException e) {
        return Map.of("error", e.getMessage());
    }
}
