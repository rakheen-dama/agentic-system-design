package com.agenticsystemdesign.dataanalystagent.desk;

import java.time.LocalDate;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code desk.*} settings in application.yaml.
 *
 * @param today     fixed, because the data is
 * @param passwords one for each login, by its name without {@code desk_}
 */
@ConfigurationProperties("desk")
public record DeskProperties(LocalDate today, String databaseUrl, Map<String, String> passwords) {

    @Override
    public String toString() {
        return "DeskProperties[" + today + "]"; // the passwords stay out of every log
    }
}
