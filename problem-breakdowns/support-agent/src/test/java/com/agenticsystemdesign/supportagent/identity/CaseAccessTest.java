package com.agenticsystemdesign.supportagent.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import com.agenticsystemdesign.supportagent.support.fakes.WebFakes;
import com.jayway.jsonpath.JsonPath;
import java.security.SecureRandom;
import java.time.Instant;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Component 1: the principal comes only from a verified token, and every case read and write is scoped by it. */
@Import(WebFakes.class)
class CaseAccessTest extends SupportTestSupport {

    @Test
    void aCustomerCanOnlyOpenAndReadTheirOwnCase() throws Exception {
        MockMvc http = http();
        TestCustomer dana = newCustomer();
        TestCustomer eve = newCustomer();

        // No token, no entry.
        http.perform(json(post("/messages"), "{\"client_message_id\":\"m1\",\"text\":\"hi\"}"))
                .andExpect(status().isUnauthorized());

        // The retailer's identity provider (dev stand-in) only vouches for people it knows.
        String danaToken = token(http, dana.id(), "CUSTOMER");
        String eveToken = token(http, eve.id(), "CUSTOMER");
        http.perform(json(post("/dev/token"), "{\"subject\":\"cust-nobody\",\"role\":\"CUSTOMER\"}"))
                .andExpect(status().isBadRequest());
        http.perform(json(post("/dev/token"), "{\"subject\":\"" + dana.id() + "\",\"role\":\"REP\"}"))
                .andExpect(status().isBadRequest());

        // Dana opens a case. The customer_id in the body (Eve's) is ignored: the token says who is writing.
        String first = "{\"client_message_id\":\"m1\",\"text\":\"My order arrived damaged.\",\"customer_id\":\""
                + eve.id() + "\"}";
        String caseId = JsonPath.read(http.perform(json(post("/messages"), first).header("Authorization", danaToken))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.seq").value(1))
                .andReturn().getResponse().getContentAsString(), "$.case_id");
        assertThat(jdbc.sql("select customer_id from cases where case_id = :c").param("c", caseId)
                .query(String.class).single()).isEqualTo(dana.id());

        // A retried first message (same client_message_id) finds the same case.
        http.perform(json(post("/messages"), first).header("Authorization", danaToken))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.case_id").value(caseId));

        // Dana reads her case and sees it in her list.
        http.perform(get("/cases/{id}", caseId).header("Authorization", danaToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.case.case_id").value(caseId))
                .andExpect(jsonPath("$.events[0].type").value("customer.message"))
                .andExpect(jsonPath("$.events[0].payload.text").value("My order arrived damaged."));
        http.perform(get("/cases").header("Authorization", danaToken))
                .andExpect(jsonPath("$[*].case_id", hasItem(caseId)));

        // To Eve, Dana's case doesn't exist: every read and write is a 404, the same as for a made-up id.
        http.perform(get("/cases/{id}", caseId).header("Authorization", eveToken)).andExpect(status().isNotFound());
        http.perform(get("/cases/{id}", "C-madeup").header("Authorization", eveToken))
                .andExpect(status().isNotFound());
        http.perform(get("/cases/{id}/events", caseId).header("Authorization", eveToken))
                .andExpect(status().isNotFound());
        http.perform(json(post("/messages"), "{\"case_id\":\"" + caseId + "\",\"client_message_id\":\"e1\","
                + "\"text\":\"Refund it to me.\"}").header("Authorization", eveToken))
                .andExpect(status().isNotFound());
        http.perform(json(post("/cases/{id}/evidence", caseId), "{\"order_id\":\"" + dana.order("O-1001")
                + "\",\"item_id\":\"" + dana.item("I-1001-1") + "\",\"text\":\"crushed\"}")
                        .header("Authorization", eveToken))
                .andExpect(status().isNotFound());
        http.perform(get("/cases").header("Authorization", eveToken))
                .andExpect(jsonPath("$[*].case_id", not(hasItem(caseId))));

        // Dana can't file evidence about Eve's order on her own case either.
        http.perform(json(post("/cases/{id}/evidence", caseId), "{\"order_id\":\"" + eve.order("O-1001")
                + "\",\"item_id\":\"" + eve.item("I-1001-1") + "\",\"text\":\"crushed\"}")
                        .header("Authorization", danaToken))
                .andExpect(status().isNotFound());

        // A customer token doesn't open the rep console; a rep's does, internal events and all.
        http.perform(get("/rep/queue").header("Authorization", danaToken)).andExpect(status().isForbidden());
        http.perform(get("/rep/cases/{id}", caseId).header("Authorization", token(http, "rep-sam", "REP")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.case.customer_id").value(dana.id()));

        // A token signed with any other key is nobody, whatever it claims.
        http.perform(get("/cases/{id}", caseId).header("Authorization", forged(dana.id())))
                .andExpect(status().isUnauthorized());
    }

    private static String token(MockMvc http, String subject, String role) throws Exception {
        String body = http.perform(json(post("/dev/token"),
                        "{\"subject\":\"" + subject + "\",\"role\":\"" + role + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.access_token");
    }

    /** A well-formed token with the right issuer and claims, signed with a key the app doesn't have. */
    private static String forged(String subject) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        var encoder = NimbusJwtEncoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256")).build();
        var claims = JwtClaimsSet.builder().issuer(TokenService.ISSUER).subject(subject).claim("role", "CUSTOMER")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims)).getTokenValue();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
