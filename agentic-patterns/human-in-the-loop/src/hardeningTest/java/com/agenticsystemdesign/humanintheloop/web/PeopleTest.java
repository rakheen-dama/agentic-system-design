package com.agenticsystemdesign.humanintheloop.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.policy.Role;
import com.agenticsystemdesign.humanintheloop.web.People.Desk;
import com.agenticsystemdesign.humanintheloop.web.People.Desk.Colleague;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class PeopleTest {

    @Test
    void nobodysTokenIsPrinted() {
        Desk desk = new Desk(Duration.ofHours(8), List.of(new Colleague("ana", Role.MANAGER, "made-up")));

        assertThat(desk.toString()).contains("ana").doesNotContain("made-up");
    }

    /** The app starts without tokens. Then nobody can decide, rather than everybody who sends nothing. */
    @Test
    void aTokenThatWasNeverSetBelongsToNobody() {
        People people = new People(new Desk(Duration.ofHours(8),
                List.of(new Colleague("ben", Role.DUTY, ""), new Colleague("ana", Role.MANAGER, "secret"))));

        assertThatThrownBy(() -> people.from("Bearer ")).hasMessageContaining("401");
        assertThatThrownBy(() -> people.from(null)).hasMessageContaining("401");
        assertThatThrownBy(() -> people.from("secret")).hasMessageContaining("401");
        assertThat(people.from("Bearer secret")).isEqualTo(new Person("ana", Role.MANAGER));
        assertThat(people.from("bearer secret")).as("the scheme's case doesn't matter").isEqualTo(new Person("ana", Role.MANAGER));
        assertThatThrownBy(() -> people.from("Bearer SECRET")).as("the token's does").hasMessageContaining("401");
    }
}
