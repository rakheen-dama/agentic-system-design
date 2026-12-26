package com.agenticsystemdesign.a2a.caterer;

import com.agenticsystemdesign.a2a.gateway.ModelGateway;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Copperpan Kitchen: the one agent in this module, and the only house with a model. */
@Configuration
@Profile("caterer")
@ComponentScan(basePackageClasses = {CatererHouse.class, ModelGateway.class})
@EnableConfigurationProperties(CatererHouse.Settings.class)
public class CatererHouse {

    /**
     * @param url        where the A2A endpoint is, as the card says it
     * @param pace       how long the work on one course takes beside the model call
     * @param callers    the bearer token of each organisation that may call
     * @param staffToken the kitchen's own, for its back office
     */
    @ConfigurationProperties("caterer")
    public record Settings(String url, LocalDate today, Duration pace, Map<String, String> callers,
                           String staffToken) {

        @Override
        public String toString() {
            return "Settings[" + url + ", " + today + ", " + pace + "]"; // the tokens stay out of every log
        }
    }
}
