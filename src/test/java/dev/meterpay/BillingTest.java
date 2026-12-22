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
    "spring.flyway.default-schema=meterpay_spec",
    "spring.datasource.hikari.connection-init-sql=SET search_path TO meterpay_spec",
    "DEMO_PASSWORD=test-account-password"
})
@AutoConfigureMockMvc
class BillingTest {
    @Autowired Billing billing;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    Principal acme = () -> "acme";
    Principal orbit = () -> "orbit";

    @org.junit.jupiter.api.BeforeAll
    static void clean(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("truncate meterpay_spec.usage_event,meterpay_spec.attempt,meterpay_spec.journal,meterpay_spec.invoice");
        jdbc.update("update meterpay_spec.subscription set cycle=1");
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
        assertEquals(1,db.queryForObject("select count(*) from journal",Integer.class));
        assertTrue(billing.pay(acme,1,payment));
        assertTrue(billing.pay(acme,1,payment));
        assertThrows(ResponseStatusException.class, () ->
            billing.pay(acme,1,new Billing.Payment(UUID.randomUUID(),true)));
        assertEquals(2,db.queryForObject("select count(*) from journal",Integer.class));
        assertThrows(DataAccessException.class, () -> db.update("delete from journal"));
        mvc.perform(get("/api").with(user("acme")))
            .andExpect(jsonPath("$.invoices[0].paid").value(true))
            .andExpect(jsonPath("$.invoices[0].declines").value(1));
    }
}
