package com.agenticsystemdesign.a2a.caterer.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.A2aApplication;
import com.agenticsystemdesign.a2a.TwoHouses;
import java.net.http.HttpResponse;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The kitchen's door: who gets in, and what a caller with a broken request reads. */
class A2aEndpointTest {

    private static final String HALL = "dev-wren-street";
    private static final String LUNCH = "{\"date\": \"2027-03-19\", \"guests\": 25, \"vegans\": 4, \"noNuts\": false}";

    private static TwoHouses houses;

    @BeforeAll
    static void start() {
        houses = new TwoHouses();
    }

    @AfterAll
    static void stop() {
        houses.close();
    }

    @BeforeEach
    void reset() {
        houses.reset();
    }

    @Test
    void withoutATokenEveryOperationIsRefusedBeforeItIsRead() {
        for (String token : new String[] {null, "", "dev-wren-stree", "dev-wren-street2"}) {
            for (String operation : List.of("SendMessage", "SendStreamingMessage", "GetTask", "ListTasks", "CancelTask",
                    "SubscribeToTask", "NoSuchMethod")) {
                HttpResponse<String> answer = houses.call(token, operation, message("m", "ROLE_USER", LUNCH));
                assertThat(answer.statusCode()).as(operation + " with " + token).isEqualTo(401);
                assertThat(answer.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
                assertThat(answer.body()).isEmpty();
            }
        }
        assertThat(houses.tasks()).isEmpty();
    }

    /** Otherwise anybody could read there what the protocol hides: every caller's tasks. */
    @Test
    void theBackOfficeIsForStaffAndStaffAreNoCaller() {
        String[] tokens = {null, "nobody", HALL, "dev-kitchen-staff"};
        int[] expected = {401, 401, 403, 200};
        for (int i = 0; i < tokens.length; i++) {
            assertThat(TwoHouses.status(houses.catererUrl("/back-office"), tokens[i])).as("look, " + tokens[i])
                    .isEqualTo(expected[i]);
            for (String action : List.of("/demo/withdraw?caller=marsh-lane&after=0", "/demo/reset")) {
                assertThat(TwoHouses.post(houses.catererUrl(action), tokens[i], "").statusCode())
                        .as(action + ", " + tokens[i]).isEqualTo(expected[i]);
            }
        }
        assertThat(houses.call("dev-kitchen-staff", "ListTasks", "{}").statusCode()).isEqualTo(401);
        assertThat(houses.call("dev-marsh-lane", "ListTasks", "{}").statusCode()).as("restored by staff").isEqualTo(200);
    }

    @Test
    void aBrokenRequestGetsItsJsonRpcError() {
        assertThat(code(TwoHouses.post(houses.catererUrl("/a2a"), HALL, "{\"jsonrpc\": "))).isEqualTo(-32700);
        assertThat(code(TwoHouses.post(houses.catererUrl("/a2a"), HALL, "[]"))).isEqualTo(-32600);
        assertThat(code(TwoHouses.post(houses.catererUrl("/a2a"), HALL, "{\"jsonrpc\": \"2.0\", \"id\": 1}")))
                .isEqualTo(-32600);
        assertThat(code(houses.call(HALL, "NoSuchMethod", "{}"))).isEqualTo(-32601);
        assertThat(code(houses.call(HALL, "GetTask", "{}"))).isEqualTo(-32602);
        assertThat(code(houses.call(HALL, "GetTask", "{\"task\": \"t\"}"))).isEqualTo(-32602);
        assertThat(code(houses.call(HALL, "GetTask", "{\"id\": {}}"))).isEqualTo(-32600);
        for (String push : List.of("CreateTaskPushNotificationConfig", "ListTaskPushNotificationConfigs")) {
            assertThat(code(houses.call(HALL, push, "{\"taskId\": \"t\", \"url\": \"http://127.0.0.1:1/hook\"}")))
                    .as(push).isNegative();
        }
        assertThat(houses.tasks()).isEmpty();
    }

    /** Found in review: the SDK returns such an error as a stream, and the id was then taken for ever. */
    @Test
    void aRefusedSendDoesNotUseUpItsMessageId() {
        assertThat(houses.call(HALL, "SendStreamingMessage", message("first", "ROLE_AGENT", LUNCH)).body())
                .contains("\"error\"");

        assertThat(houses.call(HALL, "SendStreamingMessage", message("first", "ROLE_USER", LUNCH)).body())
                .as("a task, not \"send it again\"").contains("TASK_STATE_COMPLETED");
        assertThat(houses.tasks()).hasSize(1);
        assertThat(houses.holds()).hasSize(1);
    }

    /** A2A 1.0's plain send, through the same admission as the streamed one. */
    @Test
    void aPlainSendIsOneTaskAndItsRepeatIsTheSameTask() {
        JsonNode first = TwoHouses.JSON.readTree(houses.call(HALL, "SendMessage", message("plain", "ROLE_USER", LUNCH))
                .body()).at("/result/task");
        assertThat(first.at("/status/state").asString()).isEqualTo("TASK_STATE_COMPLETED");
        JsonNode again = TwoHouses.JSON.readTree(houses.call(HALL, "SendMessage", message("plain", "ROLE_USER", LUNCH))
                .body()).at("/result/task");
        assertThat(again.path("id").asString()).isEqualTo(first.path("id").asString());
        assertThat(houses.tasks()).hasSize(1);
        assertThat(houses.holds()).hasSize(1);
    }

    @Test
    void anOrderTheKitchenCannotReadIsRejectedWithAReason() {
        for (String data : List.of("\"lunch for 40, please\"", "{}", "[]",
                LUNCH.replace("25", "25.5"), LUNCH.replace("25", "\"25\""), LUNCH.replace("25", "0"),
                LUNCH.replace("25", "201"), LUNCH.replace("4", "26"), LUNCH.replace("4", "-1"),
                LUNCH.replace("2027-03-19", "2027-02-30"), LUNCH.replace("2027-03-19", "2027-01-03"),
                LUNCH.replace("false", "\"no\""))) {
            String stream = houses.call(HALL, "SendStreamingMessage", message("m" + data.hashCode(), "ROLE_USER", data))
                    .body();
            String last = stream.lines().filter(line -> line.startsWith("data: ")).reduce((a, b) -> b).orElseThrow();
            JsonNode status = TwoHouses.JSON.readTree(last.substring(6)).at("/result/statusUpdate/status");
            assertThat(status.path("state").asString("")).as(data).isEqualTo("TASK_STATE_REJECTED");
            assertThat(status.at("/message/parts/0/text").asString("")).as(data).isNotBlank();
        }
        assertThat(houses.holds()).isEmpty();
        assertThat(houses.model().received()).isEmpty();
    }

    @Test
    void theStreamIsUtf8() {
        String name = "£9 or €11, crème brûlée 🍲"; // € and the bowl are outside ISO-8859-1
        String params = message("utf8", "ROLE_USER", LUNCH.replace("{", "{\"note\": \"" + name + "\", "));
        HttpResponse<String> stream = houses.call(HALL, "SendStreamingMessage", params);
        assertThat(stream.headers().firstValue("Content-Type").orElseThrow())
                .isEqualToIgnoringCase("text/event-stream;charset=UTF-8"); // and the body was decoded with it
        assertThat(stream.body()).contains(name).contains("TASK_STATE_COMPLETED");
    }

    @Test
    void theJarStartsAsOneHouseOnly() {
        for (String profiles : List.of("", "desk,caterer", "kitchen")) {
            Assertions.assertThatIllegalStateException()
                    .isThrownBy(() -> A2aApplication.start("--spring.profiles.active=" + profiles,
                            "--spring.main.banner-mode=off")).withMessageContaining("exactly one of the profiles");
        }
    }

    private static int code(HttpResponse<String> answer) {
        assertThat(answer.statusCode()).isEqualTo(200);
        return TwoHouses.JSON.readTree(answer.body()).at("/error/code").asInt();
    }

    private static String message(String id, String role, String data) {
        return """
                {"message": {"messageId": "%s", "role": "%s",
                 "parts": [{"mediaType": "application/json", "data": %s}]}}""".formatted(id, role, data);
    }
}
