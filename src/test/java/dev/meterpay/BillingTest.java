package dev.meterpay;

import java.security.Principal;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "DEMO_PASSWORD=acme-test-password","VIEWER_PASSWORD=viewer-test-password","ORBIT_PASSWORD=test-account-password"
})
@AutoConfigureMockMvc
class BillingTest {
    @Autowired Billing billing;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    Principal acme = () -> "acme";
    Principal orbit = () -> "orbit";

    @org.springframework.test.context.DynamicPropertySource
    static void schema(org.springframework.test.context.DynamicPropertyRegistry properties) {
        String name = "spec_" + UUID.randomUUID().toString().replace("-", "");
        properties.add("spring.flyway.default-schema", () -> name);
        properties.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + name);
    }

    @Test void browserLoginAndMetering() throws Exception {
        var login = mvc.perform(post("/login").with(csrf())
                .param("username","orbit").param("password","test-account-password"))
            .andExpect(status().is3xxRedirection()).andReturn();
        var session = (org.springframework.mock.web.MockHttpSession) login.getRequest().getSession();
        mvc.perform(get("/").session(session)).andExpect(status().isOk());
        mvc.perform(get("/app.js").session(session)).andExpect(status().isOk());
        var json = mvc.perform(get("/api").session(session)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        var token = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).get("token").asText();
        mvc.perform(post("/api/usage").session(session).header("X-CSRF-TOKEN",token)
            .contentType("application/json").content("""
                {"id":"11111111-aaaa-4444-bbbb-111111111111","cycle":1,"units":0}
                """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/plan").session(session).header("X-CSRF-TOKEN",token)
            .contentType("application/json").content("""
                {"plan":"PRO","cycle":999}
                """)).andExpect(status().isConflict());
    }

    @Test void reportingRequiresBearer() throws Exception {
        mvc.perform(get("/api/report")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/report").with(user("acme"))).andExpect(status().isForbidden());
        String json = mvc.perform(post("/reports/token").with(user("viewer")).with(csrf()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String jwt = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).get("access_token").asText();
        mvc.perform(get("/api/report").header("Authorization","Bearer "+jwt))
            .andExpect(status().isOk()).andExpect(jsonPath("$.account.tenant").value("Acme"))
            .andExpect(jsonPath("$.token").doesNotExist());
        mvc.perform(post("/api/usage").header("Authorization","Bearer "+jwt))
            .andExpect(status().isForbidden());
    }

    @Test void leapMonth() {
        var start = java.time.Instant.parse("2024-02-01T00:00:00Z");
        var end = Periods.end(start);
        assertEquals("2024-03-01T00:00:00Z",end.toString());
        var q = Periods.quote(List.of(new Periods.Segment(start,Plan.STARTER),
            new Periods.Segment(start.plusSeconds(29*43200),Plan.PRO)),end);
        assertEquals(1900,q.base());
        assertEquals(30000,q.included());
        assertEquals(1901,q.price(30001));
    }

    @Test void recoverTwoMissedMonths(@Autowired Periods periods) {
        var start = java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1)
            .minusMonths(2).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        db.update("insert into subscription(tenant,plan,period_start) values('Catchup','PRO',?)",
            java.sql.Timestamp.from(start));
        db.update("insert into plan_segment values('Catchup',1,?,'PRO')",java.sql.Timestamp.from(start));
        periods.tick();
        periods.tick();
        assertEquals(3,db.queryForObject("select cycle from subscription where tenant='Catchup'",Integer.class));
        assertEquals(5800,db.queryForObject("select sum(cents) from invoice where tenant='Catchup'",Integer.class));
    }

    @Test void pricesAtBoundary() {
        assertEquals(900,Plan.STARTER.price(10000));
        assertEquals(902,Plan.STARTER.price(10001));
        assertEquals(2901,Plan.PRO.price(50001));
    }

    @Test void accessControls() throws Exception {
        mvc.perform(get("/api")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/api/usage").with(user("viewer").roles("VIEWER")).with(csrf()))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/usage").with(user("acme").roles("ADMIN")))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/usage").with(user("acme").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    }

    @Test void concurrentCloseAndPayment() throws Exception {
        var usage = new Billing.Usage(UUID.randomUUID(),1,12000);
        var pool = Executors.newFixedThreadPool(8);
        try {
            var start = new CountDownLatch(1);
            Callable<Boolean> send = () -> {
                start.await();
                return billing.ingest(acme,usage).get("accepted");
            };
            var events = new ArrayList<Future<Boolean>>();
            for(int i=0;i<8;i++) events.add(pool.submit(send));
            start.countDown();
            int accepted=0;
            for(var event: events) if(event.get(20,TimeUnit.SECONDS)) accepted++;
            assertEquals(1,accepted);
            Callable<Long> close = () -> billing.close(acme,1);
            for(var invoice: pool.invokeAll(Collections.nCopies(8,close)))
                assertEquals(4900L,invoice.get());
        } finally { pool.shutdownNow(); }

        assertFalse(billing.ingest(acme,usage).get("accepted"));
        assertThrows(ResponseStatusException.class, () ->
            billing.ingest(acme,new Billing.Usage(usage.id(),1,1)));
        assertThrows(ResponseStatusException.class, () ->
            billing.ingest(acme,new Billing.Usage(UUID.randomUUID(),1,2)));
        assertTrue(billing.ingest(orbit,usage).get("accepted"));
        mvc.perform(get("/api").with(user("orbit")))
            .andExpect(jsonPath("$.invoices").isEmpty()).andExpect(jsonPath("$.units").value(12000));
        var payment = new Billing.Payment(UUID.randomUUID(),true);
        assertThrows(ResponseStatusException.class, () -> billing.pay(orbit,1,payment));
        assertFalse(billing.pay(acme,1,new Billing.Payment(UUID.randomUUID(),false)));
        assertEquals(1,db.queryForObject("select count(*) from journal where tenant='Acme'",Integer.class));
        assertTrue(billing.pay(acme,1,payment));
        assertTrue(billing.pay(acme,1,payment));
        assertThrows(ResponseStatusException.class, () ->
            billing.pay(acme,1,new Billing.Payment(UUID.randomUUID(),true)));
        assertEquals(2,db.queryForObject("select count(*) from journal where tenant='Acme'",Integer.class));
        assertThrows(DataAccessException.class, () -> db.update("delete from journal"));
        mvc.perform(get("/api").with(user("acme")))
            .andExpect(jsonPath("$.invoices[0].paid").value(true))
            .andExpect(jsonPath("$.invoices[0].declines").value(1));
    }
}

