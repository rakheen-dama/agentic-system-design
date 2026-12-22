package com.agenticsystemdesign.a2a;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import com.agenticsystemdesign.a2a.desk.DeskHouse;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;

/**
 * Two organisations in one jar: start it with the profile {@code desk} for the hall, and once more with {@code caterer}
 * for the kitchen. Each house scans its own package; a scan from here would give each the other's beans.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({DeskHouse.class, CatererHouse.class})
@ComponentScan("com.agenticsystemdesign.a2a.web") // GET /runs/{id}, which both houses have
public class A2aApplication {

    private static final List<String> HOUSES = List.of("desk", "caterer");

    public static void main(String[] args) {
        start(args);
    }

    /** @throws IllegalStateException unless exactly one house is asked for */
    public static ConfigurableApplicationContext start(String... args) {
        SpringApplication app = new SpringApplication(A2aApplication.class);
        app.addInitializers(context -> {
            List<String> active = List.of(context.getEnvironment().getActiveProfiles());
            if (HOUSES.stream().filter(active::contains).count() != 1) {
                throw new IllegalStateException("start this jar with exactly one of the profiles " + HOUSES
                        + ", not " + active + ": they are two organisations, and only HTTP connects them");
            }
        });
        return app.run(args);
    }
}
