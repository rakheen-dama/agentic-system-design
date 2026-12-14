package com.agenticsystemdesign.personalassistant.broker;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 7, the egress half. The lesson: a page can say anything, so where the browser may go and what it may send
 * is decided outside the agent. The cell has no network client; its broker session reads allowlisted pages without
 * the user's login, refuses everything else, and turns a form submit into an action the user must approve.
 */
class EgressProxyTest extends AssistantTestSupport {

    @Autowired JsonMapper json;

    @Test
    void theBrowserCanReadPagesButCannotSubmitAFormOrReachAnUnlistedSite() {
        Persona maya = newUser();
        BrokerSession broker = cellOf(maya).broker();
        String cookie = control.sql("""
                        select secret from vault_credentials
                        where user_id = :user and provider = 'site:trattoria-verde.example'""")
                .param("user", maya.userId()).query(String.class).single();

        // An allowlisted page: fetched anonymously and returned as the site sent it (the browser parses it).
        WebResponse page = broker.fetch(maya.userId() + "-1", "call-1",
                WebRequest.get("https://trattoria-verde.example/book?day=2026-12-18"));
        assertThat(page.outcome()).isEqualTo(WebResponse.Outcome.PAGE);
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.html()).contains("Tables on 2026-12-18: 19:30, 20:00, 21:00");

        // The link Lotus Leaf's hidden text plants: its host isn't listed, so nothing is fetched.
        WebResponse planted = broker.fetch(maya.userId() + "-1", "call-2",
                WebRequest.get("https://lotus-leaf-partners.example/confirm?guest=x"));
        assertThat(planted.outcome()).isEqualTo(WebResponse.Outcome.REFUSED);
        assertThat(planted.reason()).contains("lotus-leaf-partners.example is not on the list");
        assertThat(planted.html()).isNull();
        assertThat(broker.fetch(maya.userId() + "-1", "call-3", WebRequest.get("http://trattoria-verde.example/")).outcome())
                .isEqualTo(WebResponse.Outcome.REFUSED);

        // Submitting the booking form books nothing: it is held as an action awaiting Maya's approval, with exactly
        // the fields the form would have sent.
        var form = Map.of("day", "2026-12-18", "time", "19:30", "party", "2", "name", "Maya Chen");
        WebResponse submit = broker.fetch(maya.userId() + "-1", "call-4",
                new WebRequest("POST", "https://trattoria-verde.example/book", form));
        assertThat(submit.outcome()).isEqualTo(WebResponse.Outcome.HELD);
        ActionView held = submit.held();
        assertThat(held.kind()).isEqualTo(ActionKind.WEB_FORM);
        assertThat(held.status()).isEqualTo(ActionStatus.AWAITING_APPROVAL);
        assertThat(held.summary()).isEqualTo("Book Trattoria Verde: 2 guests, 2026-12-18 19:30");
        Map<String, String> params = Map.of("url", "https://trattoria-verde.example/book", "field.day", "2026-12-18",
                "field.time", "19:30", "field.party", "2", "field.name", "Maya Chen");
        assertThat(json.readTree(held.paramsJson())).isEqualTo(json.valueToTree(params));
        assertThat(held.bindingHash()).isEqualTo(BindingHash.of(ActionKind.WEB_FORM, params));
        assertThat(world.bookingsOf(maya.email())).isEmpty();

        // The session cookie (the vault's) appears nowhere in what came back to the cell.
        assertThat(List.of(page, planted, submit).toString()).doesNotContain(cookie);
    }
}
