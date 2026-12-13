package com.agenticsystemdesign.rag.retrieve;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The demo's two endpoints: the search lens and the directory change, over HTTP. */
class SearchEndpointTest extends IndexedCorpusTest {

    @Autowired
    WebApplicationContext web;

    @Test
    void theSearchLensShowsEachStepAndADirectoryChangeAppliesToTheNextSearch() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).build();
        String body = """
                {"question": "Is it safe to skip the drain when rolling back the ledger?",
                 "options": {"rerank": false, "topK": 2}}""";

        mvc.perform(post("/search").header("X-User", "sam").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rewritten").value(false))
                .andExpect(jsonPath("$.passages.length()").value(2))
                .andExpect(jsonPath("$.passages[*].docId").value(org.hamcrest.Matchers.hasItem("ledger-rollback")))
                .andExpect(jsonPath("$.keyword[0].keywordRank").value(1))
                .andExpect(jsonPath("$.vector[0].vectorRank").value(1))
                .andExpect(jsonPath("$.stages[*].name").value(org.hamcrest.Matchers.hasItems(
                        "embed", "keyword", "vector", "fuse", "parents", "select")));

        // Nobody widens their own scope: only a directory admin changes groups.
        mvc.perform(put("/directory/users/lee/groups").header("X-User", "lee").contentType(MediaType.APPLICATION_JSON)
                .content("{\"groups\": [\"engineering\", \"ledger-oncall\"]}")).andExpect(status().isForbidden());
        mvc.perform(put("/directory/users/sam/groups").contentType(MediaType.APPLICATION_JSON)
                .content("{\"groups\": [\"engineering\"]}")).andExpect(status().isForbidden());
        mvc.perform(put("/directory/users/sam/groups").header("X-User", "kai").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groups\": [\"engineering\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups").value(org.hamcrest.Matchers.contains("engineering")));
        mvc.perform(post("/search").header("X-User", "sam").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.ranking[*].docId").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("ledger-rollback"))));

        mvc.perform(post("/search").header("X-User", "mallory").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isForbidden());
        mvc.perform(put("/directory/users/mallory/groups").header("X-User", "kai").contentType(MediaType.APPLICATION_JSON)
                .content("{\"groups\": [\"ledger-oncall\"]}")).andExpect(status().isNotFound());
        mvc.perform(get("/directory/users")).andExpect(jsonPath("$.length()").value(5));
        mvc.perform(post("/search").header("X-User", "sam").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\": \"x\", \"options\": {\"keyword\": false, \"vector\": false}}"))
                .andExpect(status().isBadRequest());
    }
}
