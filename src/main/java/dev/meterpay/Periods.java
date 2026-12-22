package dev.meterpay;

import java.time.*;
import java.util.List;
import java.math.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class Periods {
    private final Billing billing;
    private final JdbcTemplate db;

    Periods(Billing billing, JdbcTemplate db) {
        this.billing = billing;
        this.db = db;
    }

    @Scheduled(fixedDelayString="${billing.interval:60000}")
    void tick() {
        for (String tenant : db.queryForList("select tenant from subscription where period_start < date_trunc('month',now(),'UTC')",String.class)) {
            try { billing.roll(tenant); }
            catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(Periods.class).error("Rollover failed for {}",tenant,e); }
        }
    }

    record Segment(Instant start,Plan plan) {}
    record Quote(long base,long included,long rate) {
        long price(long units) {
            return Math.addExact(base,Math.multiplyExact(Math.max(0,units-included),rate));
        }
    }

    static Instant end(Instant start) {
        return start.atZone(ZoneOffset.UTC).withDayOfMonth(1).plusMonths(1)
            .toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    // Charge each plan for its share of this cycle. The final plan prices excess units.
    static Quote quote(List<Segment> segments, Instant end) {
        BigDecimal fee = BigDecimal.ZERO, allowance = BigDecimal.ZERO;
        for (int i=0;i<segments.size();i++) {
            var s = segments.get(i);
            Instant until = i+1<segments.size() ? segments.get(i+1).start : end;
            var duration = BigDecimal.valueOf(Duration.between(s.start,until).toNanos());
            fee = fee.add(duration.multiply(BigDecimal.valueOf(s.plan.base)));
            allowance = allowance.add(duration.multiply(BigDecimal.valueOf(s.plan.included)));
        }
        var total = BigDecimal.valueOf(Duration.between(segments.getFirst().start,end).toNanos());
        return new Quote(fee.divide(total,0,RoundingMode.HALF_UP).longValueExact(),
            allowance.divide(total,0,RoundingMode.DOWN).longValueExact(),segments.getLast().plan.rate);
    }
}
