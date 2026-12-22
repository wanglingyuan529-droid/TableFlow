package com.tableflow.demo;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.function.Supplier;

public final class DemoClock extends Clock {

    static final ZoneId STORE_ZONE = ZoneId.of("Asia/Shanghai");
    private final Clock realClock = Clock.systemUTC();
    private final ThreadLocal<Instant> operationTime = new ThreadLocal<>();
    private final JdbcTemplate jdbc;
    private final State initial;

    DemoClock(JdbcTemplate jdbc, State initial) {
        this.jdbc = jdbc;
        this.initial = initial;
    }

    @Override
    public ZoneId getZone() {
        return STORE_ZONE;
    }

    @Override
    public Clock withZone(ZoneId requestedZone) {
        return STORE_ZONE.equals(requestedZone) ? this : new Clock() {
            @Override
            public ZoneId getZone() {
                return requestedZone;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return DemoClock.this.withZone(zone);
            }

            @Override
            public Instant instant() {
                return DemoClock.this.instant();
            }
        };
    }

    @Override
    public Instant instant() {
        Instant effective = operationTime.get();
        return effective == null ? state().at(wallTime()) : effective;
    }

    Instant wallTime() {
        return realClock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    State state() {
        var stored = jdbc.query("""
                SELECT scenario, virtual_anchor, wall_anchor, speed, running, next_arrival
                FROM demo_state WHERE id = 1
                """, (row, index) -> new State(
                row.getString("scenario"),
                row.getObject("virtual_anchor", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getObject("wall_anchor", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getInt("speed"), row.getBoolean("running"),
                row.getObject("next_arrival", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
        return stored.isEmpty() ? initial : stored.getFirst();
    }

    <T> T at(Instant instant, Supplier<T> action) {
        Instant prior = operationTime.get();
        operationTime.set(instant);
        try {
            return action.get();
        } finally {
            if (prior == null) {
                operationTime.remove();
            } else {
                operationTime.set(prior);
            }
        }
    }

    record State(String scenario, Instant virtualAnchor, Instant wallAnchor, int speed, boolean running,
                 Instant nextArrival) {
        Instant at(Instant wall) {
            if (!running || wall.isBefore(wallAnchor)) {
                return virtualAnchor;
            }
            return virtualAnchor.plus(Duration.between(wallAnchor, wall).multipliedBy(speed))
                    .truncatedTo(ChronoUnit.MICROS);
        }

        State withNextArrival(Instant next) {
            return new State(scenario, virtualAnchor, wallAnchor, speed, running, next);
        }
    }
}
