package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.log.Tx;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** A login is a right, so a class asks for it by a qualifier. What a parameter is called decides nothing. */
class LoginsTest {

    record Named(@Qualifier("eraser") Tx writer) { }

    record Unnamed(Tx writer) { }

    private final ApplicationContextRunner app = new ApplicationContextRunner().withUserConfiguration(Logins.class)
            .withPropertyValues("workshop.today=2026-12-01", "workshop.database-url=jdbc:postgresql://127.0.0.1:1/x",
                    "workshop.passwords.assistant=a", "workshop.passwords.writer=b", "workshop.passwords.tidy-up=c",
                    "workshop.passwords.eraser=d");

    @Test
    void theQualifierDecidesWhichLoginAClassGets() {
        app.withBean(Named.class).run(context -> assertThat(context.getBean(Named.class).writer())
                .isSameAs(context.getBean("eraser")));
        app.withBean(Unnamed.class).run(context -> assertThat(context).getFailure()
                .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class));
    }
}
