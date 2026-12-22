package dev.meterpay;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
@Transactional
class Billing {
    private final JdbcTemplate db;

    Billing(JdbcTemplate db) { this.db = db; }

    record Usage(@NotNull UUID id, @Positive int cycle, @Positive @Max(1000000000) long units) {}
    record Payment(@NotNull UUID id, @NotNull Boolean approved) {}
    record Change(@NotNull Plan plan, @Positive int cycle) {}
    record Account(String tenant, int cycle, Plan plan) {}

    private Account lock(Principal user) {
        String tenant = switch (user.getName()) {
            case "acme", "viewer" -> "Acme";
            case "orbit" -> "Orbit";
            default -> throw new ResponseStatusException(FORBIDDEN);
        };
        return db.queryForObject("select cycle, plan from subscription where tenant=? for update",
            (rs,i) -> new Account(tenant,rs.getInt(1),Plan.valueOf(rs.getString(2))),tenant);
    }

    private long units(Account a) {
        return db.queryForObject("select coalesce(sum(units),0) from usage_event where tenant=? and cycle=?",
            Long.class,a.tenant,a.cycle);
    }

    private void require(boolean ok, String reason) {
        if (!ok) throw new ResponseStatusException(CONFLICT, reason);
    }

    @GetMapping
    public Map<String,Object> dashboard(Principal user, CsrfToken csrf) {
        var a = lock(user);
        long count = units(a);
        return Map.of("account",a,"viewer",user.getName().equals("viewer"),"token",csrf.getToken(),
            "units",count,"included",a.plan.included,"estimate",a.plan.price(count),
            "invoices",db.queryForList("""
                select i.cycle,i.plan,i.units,i.cents,coalesce(bool_or(p.approved),false) paid,
                       count(p.request_id) filter(where not approved) declines
                from invoice i left join attempt p using(tenant,cycle)
                where i.tenant=? group by i.tenant,i.cycle order by i.cycle desc limit 30
                """,a.tenant),
            "journal",db.queryForList("""
                select cycle,debit,credit,cents from journal where tenant=?
                order by posted_at desc limit 30
                """,a.tenant));
    }

    @PostMapping("/plan")
    public void change(Principal user, @Valid @RequestBody Change c) {
        var a = lock(user);
        require(c.cycle == a.cycle && units(a)==0,"Plan changes require an empty open cycle");
        db.update("update subscription set plan=? where tenant=?",c.plan.name(),a.tenant);
    }

    @PostMapping("/usage")
    public Map<String,Boolean> ingest(Principal user, @Valid @RequestBody Usage u) {
        var a = lock(user);
        var old = db.queryForList("select cycle, units from usage_event where tenant=? and event_id=?",
            a.tenant,u.id);
        if (!old.isEmpty()) {
            require(old.get(0).get("units").equals(u.units) && old.get(0).get("cycle").equals(u.cycle),
                "Event ID reused with different inputs");
            return Map.of("accepted",false);
        }
        require(u.cycle==a.cycle,"Cycle closed or unavailable");
        db.update("insert into usage_event(tenant,event_id,cycle,units) values(?,?,?,?)",
            a.tenant,u.id,u.cycle,u.units);
        return Map.of("accepted",true);
    }

    @PostMapping("/cycles/{cycle}/close")
    public long close(Principal user, @PathVariable int cycle) {
        var a = lock(user);
        require(cycle>0 && cycle<=a.cycle,"Unknown cycle");
        if (cycle<a.cycle) return amount(a,cycle);
        long count = units(a);
        long cents = a.plan.price(count);
        db.update("insert into invoice(tenant,cycle,plan,units,cents) values(?,?,?,?,?)",
            a.tenant,cycle,a.plan.name(),count,cents);
        db.update("insert into journal(tenant,cycle,debit,credit,cents) values(?,?,'Receivable','Revenue',?)",
            a.tenant,cycle,cents);
        db.update("update subscription set cycle=cycle+1 where tenant=?",a.tenant);
        return cents;
    }

    private long amount(Account a,int cycle) {
        return db.queryForObject("select cents from invoice where tenant=? and cycle=?",
            Long.class,a.tenant,cycle);
    }

    @PostMapping("/invoices/{cycle}/payments")
    public boolean pay(Principal user, @PathVariable int cycle, @Valid @RequestBody Payment p) {
        var a = lock(user);
        if (cycle<=0 || cycle>=a.cycle) throw new ResponseStatusException(NOT_FOUND);
        var old = db.queryForList("select cycle,approved from attempt where tenant=? and request_id=?",
            a.tenant,p.id);
        if (!old.isEmpty()) {
            require(old.get(0).get("cycle").equals(cycle) && old.get(0).get("approved").equals(p.approved),
                "Attempt ID reused with different inputs");
            return p.approved;
        }
        require(!db.queryForObject("select exists(select 1 from attempt where tenant=? and cycle=? and approved)",
            Boolean.class,a.tenant,cycle),"Invoice already settled");
        db.update("insert into attempt(tenant,request_id,cycle,approved) values(?,?,?,?)",
            a.tenant,p.id,cycle,p.approved);
        if (p.approved) db.update("insert into journal(tenant,cycle,debit,credit,cents) values(?,?,'Cash','Receivable',?)",
            a.tenant,cycle,amount(a,cycle));
        return p.approved;
    }
}
