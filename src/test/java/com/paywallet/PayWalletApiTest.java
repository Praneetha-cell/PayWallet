package com.paywallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** End-to-end tests through the real HTTP layer, security filter chain and database. */
@SpringBootTest
@AutoConfigureMockMvc
class PayWalletApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper om;

    // ---------- Auth ----------

    @Test
    void registerThenLoginReturnsJwt() throws Exception {
        String email = newEmail();
        register(email);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "password123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        String email = newEmail();
        register(email);
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Dup", "email", email, "password", "password123"))))
                .andExpect(status().isConflict());
    }

    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        String email = newEmail();
        register(email);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "wrong-password"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void weakPasswordFailsValidation() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "A", "email", newEmail(), "password", "short"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void protectedEndpointsRequireToken() throws Exception {
        mvc.perform(get("/api/wallet")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Wallet & transfers ----------

    @Test
    void topUpIncreasesBalance() throws Exception {
        String email = newEmail();
        register(email);
        String token = login(email);

        topUp(token, "150.50");

        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(150.50));
    }

    @Test
    void topUpRejectsNonPositiveAmount() throws Exception {
        String email = newEmail();
        register(email);
        String token = login(email);
        mvc.perform(post("/api/wallet/top-up").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\": -5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transferMovesMoneyBetweenWallets() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice), bobToken = login(bob);
        topUp(aliceToken, "100.00");

        transfer(aliceToken, bob, "30.00", UUID.randomUUID().toString()).andExpect(status().isCreated());

        assertBalance(aliceToken, 70.00);
        assertBalance(bobToken, 30.00);
    }

    @Test
    void retryWithSameIdempotencyKeyDoesNotPayTwice() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice), bobToken = login(bob);
        topUp(aliceToken, "100.00");
        String key = UUID.randomUUID().toString();

        String first = transfer(aliceToken, bob, "40.00", key).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = transfer(aliceToken, bob, "40.00", key).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // Same ledger entry returned, money moved exactly once.
        org.junit.jupiter.api.Assertions.assertEquals(
                JsonPath.<Integer>read(first, "$.id"), JsonPath.<Integer>read(second, "$.id"));
        assertBalance(aliceToken, 60.00);
        assertBalance(bobToken, 40.00);
    }

    @Test
    void reusingKeyForDifferentPaymentIsRejected() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice);
        topUp(aliceToken, "100.00");
        String key = UUID.randomUUID().toString();

        transfer(aliceToken, bob, "10.00", key).andExpect(status().isCreated());
        transfer(aliceToken, bob, "20.00", key).andExpect(status().isConflict());
        assertBalance(aliceToken, 90.00);
    }

    @Test
    void insufficientFundsIsRejectedAndBalancesUntouched() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice), bobToken = login(bob);
        topUp(aliceToken, "10.00");

        transfer(aliceToken, bob, "25.00", UUID.randomUUID().toString())
                .andExpect(status().isUnprocessableEntity());

        assertBalance(aliceToken, 10.00);
        assertBalance(bobToken, 0.00);
    }

    @Test
    void cannotTransferToYourselfOrUnknownUser() throws Exception {
        String alice = newEmail();
        register(alice);
        String aliceToken = login(alice);
        topUp(aliceToken, "10.00");

        transfer(aliceToken, alice, "1.00", UUID.randomUUID().toString()).andExpect(status().isBadRequest());
        transfer(aliceToken, "nobody-" + UUID.randomUUID() + "@example.com", "1.00", UUID.randomUUID().toString())
                .andExpect(status().isNotFound());
    }

    @Test
    void transferRequiresIdempotencyKeyHeader() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice);
        topUp(aliceToken, "10.00");

        mvc.perform(post("/api/transfers").header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("toEmail", bob, "amount", "1.00"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void historyShowsTopUpsAndTransfersNewestFirst() throws Exception {
        String alice = newEmail(), bob = newEmail();
        register(alice);
        register(bob);
        String aliceToken = login(alice);
        topUp(aliceToken, "50.00");
        transfer(aliceToken, bob, "5.00", UUID.randomUUID().toString()).andExpect(status().isCreated());

        mvc.perform(get("/api/transactions").header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].type").value("TRANSFER"))
                .andExpect(jsonPath("$.content[1].type").value("TOP_UP"));
    }

    // ---------- helpers ----------

    private String newEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private String json(Object o) throws Exception {
        return om.writeValueAsString(o);
    }

    private void register(String email) throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Test User", "email", email, "password", "password123"))))
                .andExpect(status().isCreated());
    }

    private String login(String email) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", "password123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private void topUp(String token, String amount) throws Exception {
        mvc.perform(post("/api/wallet/top-up").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\": " + amount + "}"))
                .andExpect(status().isCreated());
    }

    private org.springframework.test.web.servlet.ResultActions transfer(
            String token, String toEmail, String amount, String key) throws Exception {
        return mvc.perform(post("/api/transfers").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"toEmail\": \"" + toEmail + "\", \"amount\": " + amount + "}"));
    }

    private void assertBalance(String token, double expected) throws Exception {
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(expected));
    }
}
