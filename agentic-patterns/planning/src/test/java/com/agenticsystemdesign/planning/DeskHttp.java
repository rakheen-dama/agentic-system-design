package com.agenticsystemdesign.planning;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The module's endpoints, as a test calls them. */
record DeskHttp(MockMvc http, JsonMapper json) {

    JsonNode get(String path) {
        return send(MockMvcRequestBuilders.get(path));
    }

    /** @param body names and values, in turn */
    JsonNode post(String path, Object... body) {
        Map<String, Object> fields = new HashMap<>();
        for (int i = 0; i < body.length; i += 2) {
            fields.put((String) body[i], body[i + 1]);
        }
        return send(MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(fields)));
    }

    JsonNode batch(String id) {
        return get("/factory").path("batches").valueStream()
                .filter(batch -> batch.path("batch").asString().equals(id)).findFirst().orElseThrow();
    }

    private JsonNode send(MockHttpServletRequestBuilder request) {
        try {
            return json.readTree(http.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsByteArray());
        } catch (Exception e) {
            throw new AssertionError(request + " failed", e);
        }
    }
}
