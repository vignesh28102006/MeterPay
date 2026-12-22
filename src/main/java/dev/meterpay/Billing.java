package dev.meterpay;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.sql.Timestamp;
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

    private final Updates updates;
    private final Clock clock;
    Billing(JdbcTemplate db,Updates updates,Clock clock) {
        this.db = db;
        this.updates = updates;
        this.clock = clock;
    }

    record Usage(@NotNull UUID id, @Positive int cycle, @Positive @Max(1000000000) long units) {}
    record Payment(@NotNull UUID id, @NotNull Boolean approved) {}
    record Change(@NotNull Plan plan, @Positive int cycle) {}
    record Account(String tenant, int cycle, Plan plan,Instant start,long revision) {}

    static String tenant(Principal user) {
        return switch (user.getName()) {
            case "acme", "viewer" -> "Acme";
            case "orbit" -> "Orbit";
            default -> throw new ResponseStatusException(FORBIDDEN);
        };
    }

    private Account read(String tenant) {
        return db.queryForObject("select cycle,plan,period_start,revision from subscription where tenant=? for update",
            (rs,i) -> new Account(tenant,rs.getInt(1),Plan.valueOf(rs.getString(2)),
                rs.getTimestamp(3).toInstant(),rs.getLong(4)),tenant);
    }

    private Account lock(Principal user) { return roll(tenant(user)); }

    public Account roll(String tenant) {
        Account a = read(tenant);
        while (!clock.instant().isBefore(Periods.end(a.start))) {
            issue(a,Periods.end(a.start));
            a = read(tenant);
        }
        return a;
    }

    private Periods.Quote quote(Account a) {
        var segments = db.query("select starts_at,plan from plan_segment where tenant=? and cycle=? order by starts_at",
            (rs,i) -> new Periods.Segment(rs.getTimestamp(1).toInstant(),Plan.valueOf(rs.getString(2))),a.tenant,a.cycle);
        return Periods.quote(segments,Periods.end(a.start));
    }

    private void changed(Account a) {
        db.update("update subscription set revision=revision+1 where tenant=?",a.tenant);
        updates.changed(a.tenant);
    }

    @GetMapping("/report")
    public Map<String,Object> report(Principal user) {
        var a = lock(user);
        long count = updates.units(a.tenant,a.revision,()->units(a));
        return Map.of("account",a,"units",count,"estimate",quote(a).price(count));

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
        long count = updates.units(a.tenant,a.revision,()->units(a));
        var q = quote(a);
        return Map.of("end",Periods.end(a.start),"base",q.base(),"account",a,"viewer",user.getName().equals("viewer"),"token",csrf.getToken(),
            "units",count,"included",q.included(),"estimate",q.price(count),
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
        require(c.cycle == a.cycle,"Cycle closed");
        if (a.plan==c.plan) return;
        Instant at = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        require(at.isBefore(Periods.end(a.start)),"Refresh cycle");
        db.update("""
            insert into plan_segment values(?,?,?,?)
            on conflict(tenant,cycle,starts_at) do update set plan=excluded.plan
            """,a.tenant,a.cycle,Timestamp.from(at),c.plan.name());
        changed(a);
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
        changed(a);
        return Map.of("accepted",true);
    }

    @PostMapping("/cycles/{cycle}/close")
    public long close(Principal user, @PathVariable int cycle) {
        var a = lock(user);
        require(cycle>0 && cycle<=a.cycle,"Unknown cycle");
        if (cycle<a.cycle) return amount(a,cycle);
        return issue(a,clock.instant());
    }

    private long issue(Account a, Instant next) {
        int cycle = a.cycle;
        long count = units(a);
        var q = quote(a);
        long cents = q.price(count);
        db.update("""
            insert into invoice(tenant,cycle,plan,units,cents,period_start,period_end,base_cents,included,rate)
            values(?,?,?,?,?,?,?,?,?,?)
            """,a.tenant,cycle,a.plan.name(),count,cents,Timestamp.from(a.start),Timestamp.from(next),
            q.base(),q.included(),q.rate());
        db.update("insert into journal(tenant,cycle,debit,credit,cents) values(?,?,'Receivable','Revenue',?)",
            a.tenant,cycle,cents);
        db.update("update subscription set cycle=cycle+1,period_start=? where tenant=?",Timestamp.from(next),a.tenant);
        db.update("insert into plan_segment values(?,?,?,?)",a.tenant,cycle+1,Timestamp.from(next),a.plan.name());
        changed(a);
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
        changed(a);
        return p.approved;
    }
}
