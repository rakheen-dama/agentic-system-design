package com.agenticsystemdesign.llmfundamentals.structured;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest.Sampling;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The lesson's structured-output example: pull a city and country out of a message so the app can search
 * with them. Two modes, to compare: ask for JSON in the prompt only, or also give the API the schema.
 */
public class PlaceExtractor {

    /** What the search needs. */
    public record Place(@NotBlank String city, @NotBlank String country) { }

    public enum Mode { PROMPT_ONLY, SCHEMA }

    /** The places the search knows. The semantic check validates the pair against this list. */
    static final Map<String, String> KNOWN = Map.of(
            "paris", "France", "lyon", "France", "berlin", "Germany", "munich", "Germany",
            "madrid", "Spain", "barcelona", "Spain", "cape town", "South Africa", "tokyo", "Japan",
            "lisbon", "Portugal", "rome", "Italy");

    private static final String SYSTEM = """
            Extract the city and country the user's message is about.
            Reply with a JSON object with the string fields "city" and "country".""";

    private final StructuredCall structured;

    public PlaceExtractor(StructuredCall structured) {
        this.structured = structured;
    }

    public StructuredCall.Result<Place> extract(String runId, String text, Mode mode, int maxRetries) {
        ModelRequest request = ModelRequest.of(runId, "extract-place",
                        List.of(Message.system(SYSTEM), Message.user(text)))
                .withMaxOutputTokens(200).withSampling(Sampling.greedy());
        if (mode == Mode.SCHEMA) {
            request = request.withSchema(Schemas.PLACE);
        }
        return structured.call(request, Place.class, PlaceExtractor::check, maxRetries, StreamListener.NONE);
    }

    /** Valid JSON isn't enough: the city has to be one we know, in the country it's actually in. */
    static List<String> check(Place p) {
        String expected = KNOWN.get(p.city().strip().toLowerCase(Locale.ROOT));
        if (expected == null) {
            return List.of(p.city() + " is not a place the search knows");
        }
        if (!expected.equalsIgnoreCase(p.country().strip())) {
            return List.of(p.city() + " is in " + expected + ", not " + p.country());
        }
        return List.of();
    }
}
