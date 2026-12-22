package com.agenticsystemdesign.resourceawareoptimization.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelRequest;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OrderPromptTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Every number in the README was measured with this wording. Red: probe the new one before changing the file. */
    @Test
    void thePromptAndSchemaAreTheOnesThatWereProbed() throws IOException {
        JsonNode probed = JSON.readTree(new ClassPathResource("probed-request.json").getInputStream());
        ModelRequest request = OrderPrompt.request(new Tier(Tier.Id.FAST, null, false, 300, 0.0), "A note.");

        assertThat(request.messages().getFirst().content()).isEqualTo(probed.path("system").asString());
        assertThat(request.responseSchema().toString()).as("the order of the fields counts too")
                .isEqualTo(probed.path("format").toString());
        assertThat(request.temperature()).isZero();
        assertThat(request.maxOutputTokens()).isEqualTo(300);
    }

    @Test
    void aReplyThatBreaksTheSchemaIsUnusableAndNotAnError() {
        assertUnusable("[]", "the reply holds no order lines");
        assertUnusable("", "the reply");
        assertUnusable("{\"lines\": []}", "the reply holds no order lines");
        assertUnusable("{\"lines\": \"none\"}", "the reply holds no order lines");
        assertUnusable("{\"lines\": [7]}", "a line has no whole number as its quantity");
        assertUnusable(line("\"PN-GEL\"", "\"20\"", "\"SINGLE\""), "a line has no whole number as its quantity");
        assertUnusable(line("\"PN-GEL\"", "2.5", "\"SINGLE\""), "a line has no whole number as its quantity");
        assertUnusable(line("\"PN-GEL\"", "99999999999", "\"SINGLE\""), "a line has no whole number as its quantity");
        assertUnusable(line("\"PN-RED\"", "20", "\"SINGLE\""), "a line has an unknown sku");
        assertUnusable(line("\"PN-GEL\"", "20", "\"CRATE\""), "a line is neither SINGLE nor BOX");
        assertUnusable(line("\"PN-GEL\"", "20", "null"), "a line is neither SINGLE nor BOX");
    }

    private static void assertUnusable(String content, String why) {
        assertThatThrownBy(() -> OrderPrompt.parse(ScriptedModel.reply(content)))
                .isInstanceOf(UnusableReplyException.class).hasMessageStartingWith(why);
    }

    private static String line(String sku, String quantity, String soldAs) {
        return "{\"lines\": [{\"sku\": %s, \"quantity\": %s, \"sold_as\": %s}]}".formatted(sku, quantity, soldAs);
    }
}
