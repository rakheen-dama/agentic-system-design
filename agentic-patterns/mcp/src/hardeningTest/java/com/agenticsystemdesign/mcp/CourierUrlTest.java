package com.agenticsystemdesign.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The whole way of a setting into the app: Spring reads it before we do, and quotes a text that it can't make sense of. */
@ExtendWith(OutputCaptureExtension.class)
class CourierUrlTest {

    @Test
    void noStartThatFailsShowsAPasswordInTheCouriersUrl(CapturedOutput output) {
        for (String password : List.of("pw11#{pw22", "pw11${pw22}", "pw11#{pw22}", "11/pw22")) {
            Throwable refused = catchThrowable(() -> new SpringApplicationBuilder(McpApplication.class)
                    .web(WebApplicationType.NONE).run("--agent.model.provider=scripted",
                            "--workshop.orders-log=build/orders-logs/CourierUrlTest.log",
                            "--workshop.courier-url=https://staff:" + password + "@courier.example/mcp"));

            StringWriter printed = new StringWriter();
            refused.printStackTrace(new PrintWriter(printed));
            assertThat(printed + output.getAll()).as(password).contains("courier's URL isn't a plain address")
                    .doesNotContain("staff", "pw11", "pw22");
        }
    }
}
