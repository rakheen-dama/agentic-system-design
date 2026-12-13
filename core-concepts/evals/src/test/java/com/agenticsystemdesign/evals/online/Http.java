package com.agenticsystemdesign.evals.online;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The production endpoints as a test calls them: JSON in, JSON out, a 2xx expected unless a status is given. */
public record Http(MockMvc mvc, JsonMapper json) {

    public JsonNode post(String path, Map<String, ?> body) throws Exception {
        return send(MockMvcRequestBuilders.post(path), body, 0);
    }

    public JsonNode post(String path, Map<String, ?> body, int expectedStatus) throws Exception {
        return send(MockMvcRequestBuilders.post(path), body, expectedStatus);
    }

    public JsonNode patch(String path, Map<String, ?> body) throws Exception {
        return send(MockMvcRequestBuilders.patch(path), body, 0);
    }

    public JsonNode get(String path) throws Exception {
        return json.readTree(mvc.perform(MockMvcRequestBuilders.get(path))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** {@code POST /support/chat}. */
    public JsonNode chat(String customerId, String message) throws Exception {
        return post("/support/chat", Map.of("customerId", customerId, "message", message));
    }

    /** {@code POST /online/experiments}; returns the experiment id. */
    public String startExperiment(String baseline, String candidate, int candidatePct, String shadow)
            throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("baseline", baseline, "candidate", candidate,
                "candidatePct", candidatePct));
        if (shadow != null) {
            body.put("shadow", shadow);
        }
        return post("/online/experiments", body).get("experimentId").asString();
    }

    private JsonNode send(MockHttpServletRequestBuilder request, Map<String, ?> body, int expectedStatus)
            throws Exception {
        var result = mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(expectedStatus == 0 ? status().is2xxSuccessful() : status().is(expectedStatus))
                .andReturn();
        String text = result.getResponse().getContentAsString();
        return text.isEmpty() ? json.createObjectNode() : json.readTree(text);
    }
}
