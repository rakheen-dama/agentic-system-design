package com.agenticsystemdesign.llmfundamentals.web;

import com.agenticsystemdesign.llmfundamentals.policy.PrefixCacheDemo;
import com.agenticsystemdesign.llmfundamentals.structured.PlaceExtractor;
import com.agenticsystemdesign.llmfundamentals.structured.PlaceExtractor.Place;
import com.agenticsystemdesign.llmfundamentals.structured.StructuredCall;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Structured output and prompt caching, each on its own. */
@RestController
class PromptController {

    private final PlaceExtractor places;
    private final PrefixCacheDemo prefixCache;

    PromptController(PlaceExtractor places, PrefixCacheDemo prefixCache) {
        this.places = places;
        this.prefixCache = prefixCache;
    }

    record ExtractRequest(String text, PlaceExtractor.Mode mode, Integer retries) { }

    record ExtractView(boolean ok, Place place, List<StructuredCall.Attempt> attempts, double costUsd) { }

    @PostMapping("/llm/extract-place")
    ExtractView extract(@RequestAttribute(RunInterceptor.RUN_ID) String runId, @RequestBody ExtractRequest req) {
        var result = places.extract(runId, req.text(), req.mode() == null ? PlaceExtractor.Mode.SCHEMA : req.mode(),
                req.retries() == null ? 0 : Math.min(req.retries(), 3));
        return new ExtractView(result.ok(), result.value(), result.attempts(), result.costUsd());
    }

    @PostMapping("/llm/prefix-cache")
    List<PrefixCacheDemo.Call> prefixCache(@RequestAttribute(RunInterceptor.RUN_ID) String runId,
                                          @RequestParam(defaultValue = "false") boolean bust) {
        return prefixCache.run(runId, bust);
    }
}
