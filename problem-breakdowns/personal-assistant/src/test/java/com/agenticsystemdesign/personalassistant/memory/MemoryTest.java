package com.agenticsystemdesign.personalassistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.memory.Memories.SeedNote;
import com.agenticsystemdesign.personalassistant.memory.Memory.NoteHit;
import com.agenticsystemdesign.personalassistant.memory.Memory.ProfileFact;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.task.TaskStatus;
import com.agenticsystemdesign.personalassistant.task.TaskStore;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Components 10 to 12, the user's memory. The lesson: one memory file the model keeps rewriting is the bad answer;
 * separate searchable notes are good; a small current profile loaded into every call, next to searchable notes, is
 * great. The profile must change only for a lasting change the user stated ("visiting Boston next week" is not "moved
 * to Boston"), and forgetting must reach the profile, the notes and the index, and stay forgotten.
 */
class MemoryTest extends AssistantTestSupport {

    @Autowired TaskStores tasks;
    @Autowired Memories memories;
    @Autowired MemoryCommands commands;
    @Autowired JsonMapper json;

    @Test
    void theProfileChangesOnlyForALastingChangeAndKeepsItsHistory() {
        Persona maya = newUser();
        Cell cell = cellOf(maya);
        Memory memory = memories.of(cell);
        memories.seed(cell, List.of(new ProfileFact("home_city", "Seattle"), new ProfileFact("diet", "vegetarian")),
                List.of());

        // A lasting change in the user's own words, and an update the user never said.
        finishedTask(cell, "move-1", "We moved to Boston last month, so suggest places near us.",
                "Snow expected in Boston tonight", "Noted, I'll look around Boston from now on.");
        model.when("We moved to Boston", ScriptedModel.MEMORY, request -> ScriptedModel.text("""
                {"profile_updates": [
                  {"key": "Home City", "value": "Boston", "evidence": "we moved to Boston last month",
                   "change": "LASTING"},
                  {"key": "favourite_food", "value": "sushi", "evidence": "I love sushi", "change": "LASTING"}],
                 "notes": []}"""));
        commands.taskFinished(maya.userId(), "move-1", 1);
        awaitJob(cell, "move-1", 1);

        assertThat(memory.profile()).containsExactly(new ProfileFact("diet", "vegetarian"),
                new ProfileFact("home_city", "Boston"));
        // The old value is history: closed, not deleted; only the current row loads.
        assertThat(rows(cell, "home_city")).containsExactly("Seattle (closed)", "Boston (current)");
        assertThat(jobResult(cell, "move-1", 1).refused()).containsExactly(
                "profile favourite_food: the user never said this");
        // The job saw what the user said and the final reply, not the tool result (a web page isn't the user).
        String prompt = model.received(ScriptedModel.MEMORY).getFirst().messages().getLast().content();
        assertThat(prompt).contains("User: We moved to Boston", "Assistant: Noted", "- home_city: Seattle")
                .doesNotContain("Snow expected");

        // A trip is temporary: it becomes a note, and the profile stays as it was.
        finishedTask(cell, "trip-1", "I'm visiting Boston next week for a conference, any coffee tips?", null,
                "Try the cafés near the convention centre.");
        model.when("visiting Boston", ScriptedModel.MEMORY, request -> ScriptedModel.text("""
                {"profile_updates": [
                  {"key": "current_city", "value": "Boston", "evidence": "I'm visiting Boston next week",
                   "change": "TEMPORARY"}],
                 "notes": []}"""));
        commands.taskFinished(maya.userId(), "move-1", 1); // the first job delivered again (a retried signal)
        commands.taskFinished(maya.userId(), "trip-1", 1);
        awaitJob(cell, "trip-1", 1);

        assertThat(memory.profile()).containsExactly(new ProfileFact("diet", "vegetarian"),
                new ProfileFact("home_city", "Boston"));
        NoteHit trip = memory.search("conference trip to Boston", null, null, 4).getFirst();
        assertThat(trip.title()).isEqualTo("current city: Boston");
        assertThat(trip.excerpt()).contains("I'm visiting Boston next week");
        assertThat(trip.sourceTaskId()).isEqualTo("trip-1");
        assertThat(trip.happenedOn()).isEqualTo(LocalDate.of(2026, 12, 14));
        // The repeated job did nothing twice: no second model call, no third row.
        assertThat(model.received(ScriptedModel.MEMORY)).hasSize(2);
        assertThat(rows(cell, "home_city")).hasSize(2);
        assertThat(cell.jdbc().sql("select count(*) from memory_jobs where task_id = 'move-1'").query(Integer.class)
                .single()).isEqualTo(1);
    }

    @Test
    void memorySearchFindsNotesByMeaningOrNameWithinADateRange() {
        Persona maya = newUser();
        Persona jordan = newUser();
        memories.seed(cellOf(maya), List.of(), List.of(
                new SeedNote("Dinner at Trattoria Verde",
                        "Maya and Rui loved the mushroom risotto and the tiramisu at Trattoria Verde.",
                        LocalDate.of(2026, 11, 20)),
                new SeedNote("Birthday lunch at Trattoria Verde",
                        "Rui's birthday lunch at Trattoria Verde; the terrace was closed.", LocalDate.of(2025, 5, 10)),
                new SeedNote("Ember & Oak was too loud",
                        "Rui found the steakhouse Ember & Oak too loud for a quiet evening.",
                        LocalDate.of(2026, 10, 3)),
                new SeedNote("Flight to Lisbon", "Booked Skylark Air to Lisbon for the March holiday.",
                        LocalDate.of(2026, 9, 15))));
        Memory memory = memories.of(cellOf(maya));

        // By name: the words find both visits first, each with its date and the excerpt.
        List<NoteHit> byName = memory.search("Trattoria Verde", null, null, 4);
        assertThat(byName.subList(0, 2)).extracting(NoteHit::title)
                .containsExactlyInAnyOrder("Dinner at Trattoria Verde", "Birthday lunch at Trattoria Verde");
        assertThat(byName.getFirst().happenedOn()).isNotNull();
        assertThat(byName.getFirst().excerpt()).contains("Trattoria Verde");

        // By meaning: no word of the query is in the note ("Italian", "place", "liked"); the vectors find it.
        assertThat(memory.search("that Italian place we liked", null, null, 4).getFirst().title())
                .contains("Trattoria Verde");

        // Within dates: the older visit is out, whatever it matches.
        assertThat(memory.search("Trattoria Verde", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 14), 4))
                .extracting(NoteHit::title)
                .contains("Dinner at Trattoria Verde").doesNotContain("Birthday lunch at Trattoria Verde");

        // Jordan's memory is his own database: nothing of Maya's is there to find.
        assertThat(memories.of(cellOf(jordan)).search("Trattoria Verde", null, null, 4)).isEmpty();
    }

    @Test
    void aForgottenFactIsGoneEverywhereAndIsNotLearnedAgain() throws Exception {
        Persona maya = newUser();
        Cell cell = cellOf(maya);
        Memory memory = memories.of(cell);
        memories.seed(cell, List.of(new ProfileFact("home_address", "9 Elm Road, Seattle"),
                new ProfileFact("diet", "vegetarian")), List.of());

        // A conversation teaches a new address: the profile changes (the old one kept as history), and a note.
        finishedTask(cell, "address-1", "Our new home address is 14 Pine Street, Boston.", null,
                "Thanks, I'll use 14 Pine Street from now on.");
        String proposal = """
                {"profile_updates": [
                  {"key": "home_address", "value": "14 Pine Street, Boston",
                   "evidence": "Our new home address is 14 Pine Street, Boston", "change": "LASTING"}],
                 "notes": [{"title": "New home address",
                            "body": "Maya's new home address is 14 Pine Street, Boston.",
                            "happened_on": "2026-12-14"}]}""";
        model.when("14 Pine Street", ScriptedModel.MEMORY, request -> ScriptedModel.text(proposal));
        commands.taskFinished(maya.userId(), "address-1", 1);
        awaitJob(cell, "address-1", 1);
        assertThat(rows(cell, "home_address")).containsExactly("9 Elm Road, Seattle (closed)",
                "14 Pine Street, Boston (current)");

        // The user asks, over their own channel, to forget it.
        String token = token(maya);
        http().perform(post("/memory/forget").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"what\": \"my home address\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.removed", hasItems("profile: home_address", "note: New home address")));

        // Gone from the profile (history included), the notes and the search index.
        assertThat(rows(cell, "home_address")).isEmpty();
        http().perform(get("/memory").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.length()").value(1))
                .andExpect(jsonPath("$.profile[0].key").value("diet"))
                .andExpect(jsonPath("$.notes.length()").value(0));
        assertThat(memory.search("14 Pine Street", null, null, 4)).isEmpty();

        // The conversation that taught it runs again; the model proposes it again; the tombstones refuse it.
        int run = tasks.of(cell).startRun("address-1", "r2");
        model.when("14 Pine Street", ScriptedModel.MEMORY, request -> ScriptedModel.text(proposal));
        commands.taskFinished(maya.userId(), "address-1", run);
        awaitJob(cell, "address-1", run);
        assertThat(jobResult(cell, "address-1", run).refused()).containsExactly(
                "profile home_address: forgotten", "note: forgotten");
        assertThat(memory.profile()).containsExactly(new ProfileFact("diet", "vegetarian"));
        assertThat(memory.search("14 Pine Street", null, null, 4)).isEmpty();
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** A task run that finished: the user's message, optionally a tool's result, the assistant's reply. */
    private void finishedTask(Cell cell, String taskId, String userText, String toolResult, String reply) {
        TaskStore store = tasks.of(cell);
        store.create(taskId, userText);
        int run = store.startRun(taskId, "r1");
        store.append(taskId, run, Message.user(userText), "user-1");
        if (toolResult != null) {
            var call = model.call("web_search", "{\"query\": \"Boston\"}");
            store.append(taskId, run, Message.assistant("", List.of(call)), "model-1");
            store.append(taskId, run, Message.toolResult(call.id(), call.name(), toolResult), "tool-1");
        }
        store.append(taskId, run, Message.assistant(reply), "model-2");
        store.update(taskId, TaskStatus.DONE, reply);
    }

    private static void awaitJob(Cell cell, String taskId, int run) {
        Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> cell.jdbc()
                .sql("select exists (select 1 from memory_jobs where task_id = :t and run = :r)")
                .param("t", taskId).param("r", run).query(Boolean.class).single());
    }

    private MemoryActivities.JobResult jobResult(Cell cell, String taskId, int run) {
        String result = cell.jdbc().sql("select result::text from memory_jobs where task_id = :t and run = :r")
                .param("t", taskId).param("r", run).query(String.class).single();
        return json.readValue(result, MemoryActivities.JobResult.class);
    }

    private static List<String> rows(Cell cell, String key) {
        return cell.jdbc().sql("""
                        select value || case when valid_to is null then ' (current)' else ' (closed)' end
                        from profile_facts where key = :k order by fact_id""")
                .param("k", key).query(String.class).list();
    }

    private String token(Persona persona) throws Exception {
        String body = http().perform(post("/dev/token").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\": \"" + persona.userId() + "\", \"role\": \"USER\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("accessToken").asString();
    }
}
