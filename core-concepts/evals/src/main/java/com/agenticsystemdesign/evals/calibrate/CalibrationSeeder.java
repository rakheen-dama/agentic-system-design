package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.seed.Seeder;
import com.agenticsystemdesign.evals.seed.Yaml;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Loads {@code calibration/items.yaml}: each item into calibration_items (without its labels, so the judge can't
 * see them), and each per-check verdict into human_labels under the file's reviewer. Idempotent: an item or a
 * label that exists is left as it is; a second opinion is a new reviewer, not an edit.
 */
@Component
public class CalibrationSeeder implements Seeder {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcClient jdbc;

    CalibrationSeeder(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    @Transactional
    public void seed() {
        JsonNode file = Yaml.read("calibration/items.yaml");
        String reviewer = file.path("reviewer").asString();
        for (JsonNode item : file.path("items")) {
            String itemId = item.path("itemId").asString();
            ObjectNode body = ((ObjectNode) item).deepCopy();
            body.remove("labels");
            jdbc.sql("""
                    insert into calibration_items (item_id, split, body) values (?, ?, cast(? as jsonb))
                    on conflict (item_id) do nothing""")
                    .params(itemId, item.path("split").asString(), JSON.writeValueAsString(body)).update();
            item.path("labels").properties().forEach(label -> jdbc.sql("""
                    insert into human_labels (item_id, check_name, reviewer, verdict) values (?, ?, ?, ?)
                    on conflict (item_id, check_name, reviewer) do nothing""")
                    .params(itemId, label.getKey(), reviewer, label.getValue().asString()).update());
        }
    }
}
