package com.agenticsystemdesign.a2a.desk;

import com.agenticsystemdesign.a2a.run.Runs;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Wren Street Hall: an ordinary application with no model. */
@Configuration
@Profile("desk")
@ComponentScan
@EnableConfigurationProperties(DeskHouse.Settings.class)
public class DeskHouse {

    /** @param callLimit for one plain call to a partner */
    @ConfigurationProperties("desk")
    public record Settings(LocalDate today, Duration callLimit, List<PartnerSettings> partners) { }

    /** Another organisation we may call: its name, the address it gave us, and the token it gave us for that address. */
    public record PartnerSettings(String name, String url, String token) {

        /** A partner without a token would be sent "Bearer null": the hall refuses to start instead. */
        public PartnerSettings {
            if (name == null || name.isBlank() || url == null || url.isBlank() || token == null || token.isBlank()) {
                throw new IllegalArgumentException("a partner needs a name, a url and a token: " + name + ", " + url);
            }
        }

        @Override
        public String toString() {
            return "PartnerSettings[" + name + ", " + url + "]"; // the token stays out of every log
        }
    }

    /** For their traces only: no model call is ever made here, so the limits are never used. */
    @Bean
    Runs runs() {
        return new Runs(0.01, 1);
    }
}
