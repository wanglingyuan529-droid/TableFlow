package com.tableflow.service;

import com.tableflow.domain.Restaurant.DiningTable;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import com.tableflow.domain.Restaurant.TicketStatus;
import com.tableflow.domain.Restaurant.TicketView;
import com.tableflow.repository.RestaurantMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class WaitEstimator {

    private static final int MINIMUM_SAMPLES = 5;
    private static final int FALLBACK_CLEAN_MINUTES = 5;

    private final JdbcClient jdbc;
    private final RestaurantMapper mapper;
    private final RestaurantService restaurant;
    private final Clock clock;

    public WaitEstimator(JdbcClient jdbc, RestaurantMapper mapper, RestaurantService restaurant, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.restaurant = restaurant;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Estimate estimate(String id, String accessToken) {
        TicketView visitor = restaurant.customerTicket(id, accessToken);
        if (visitor.status() != TicketStatus.WAITING) {
            return new Estimate(null, null, 0);
        }
        Instant now = clock.instant();
        History history = jdbc.sql("""
                SELECT COUNT(*) AS sample_count,
                       COALESCE(AVG(TIMESTAMPDIFF(SECOND, a.seated_at, a.ended_at)), 0) AS mean_dining,
                       COALESCE(AVG(TIMESTAMPDIFF(SECOND, a.ended_at, a.cleaned_at)), :default_cleanup) AS mean_clean
                FROM allocations a
                JOIN dining_tables d ON d.code = a.table_code
                WHERE d.category = :category AND a.ended_at >= :since AND a.ended_at <= :now
                  AND TIMESTAMPDIFF(SECOND, a.seated_at, a.ended_at) >= 300
                """).param("category", visitor.category().name())
                .param("since", Timestamp.from(now.minus(Duration.ofDays(30)))).param("now", Timestamp.from(now))
                .param("default_cleanup", FALLBACK_CLEAN_MINUTES * 60)
                .query((rows, index) -> new History(rows.getInt("sample_count"), rows.getLong("mean_dining"),
                        rows.getLong("mean_clean"))).single();
        if (history.samples() < MINIMUM_SAMPLES) {
            return new Estimate(null, null, history.samples());
        }

        Map<String, Use> active = jdbc.sql("""
                SELECT a.table_code, a.seated_at, t.hold_until
                FROM allocations a JOIN tickets t ON t.id = a.ticket_id
                WHERE a.ended_at IS NULL
                """).query((rows, index) -> new Use(rows.getString("table_code"),
                        readTimestamp(rows.getTimestamp("seated_at")), readTimestamp(rows.getTimestamp("hold_until"))))
                .list().stream().collect(Collectors.toMap(Use::code, use -> use));

        List<Slot> slots = new ArrayList<>();
        for (DiningTable table : mapper.tables()) {
            if (table.category() == visitor.category() && table.status() != TableStatus.DISABLED) {
                slots.add(new Slot(table, availableIn(table, active.get(table.code()), now, history)));
            }
        }

        List<Ticket> waiting = mapper.waitingTickets(visitor.category());
        for (Ticket party : waiting) {
            Slot quickest = slots.stream()
                    .filter(slot -> slot.table.capacity() >= party.partySize())
                    .min(Comparator.comparingLong((Slot slot) -> slot.readyIn)
                            .thenComparing(slot -> slot.table.code())).orElse(null);
            if (party.id().equals(id)) {
                if (quickest == null) {
                    return new Estimate(null, null, history.samples());
                }
                long soonest = quickest.readyIn;
                if (soonest == 0) {
                    return new Estimate(0L, 5L, history.samples());
                }
                long low = Math.max(0, (long) Math.floor(soonest * .8 / 300) * 5);
                long high = Math.max(low + 5, (long) Math.ceil(soonest * 1.2 / 300) * 5);
                return new Estimate(low, high, history.samples());
            }
            if (quickest != null) {
                quickest.readyIn += history.diningSeconds() + history.cleanSeconds();
            }
        }
        return new Estimate(null, null, history.samples());
    }

    private long availableIn(DiningTable table, Use use, Instant now, History history) {
        return switch (table.status()) {
            case AVAILABLE -> 0;
            case CLEANING -> history.cleanSeconds();
            case RESERVED -> (use == null || use.holdUntil() == null ? 0
                    : Math.max(0, Duration.between(now, use.holdUntil()).getSeconds()))
                    + history.diningSeconds() + history.cleanSeconds();
            case OCCUPIED -> use == null || use.seatedAt() == null
                    ? history.diningSeconds() + history.cleanSeconds()
                    : Math.max(0, history.diningSeconds() - Duration.between(use.seatedAt(), now).getSeconds())
                            + history.cleanSeconds();
            case DISABLED -> throw new IllegalArgumentException("暂停使用的餐桌不能参与等候估算");
        };
    }

    private static Instant readTimestamp(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static final class Slot {
        private final DiningTable table;
        private long readyIn;

        Slot(DiningTable table, long readyIn) {
            this.table = table;
            this.readyIn = readyIn;
        }
    }

    private record History(int samples, long diningSeconds, long cleanSeconds) {
    }

    private record Use(String code, Instant seatedAt, Instant holdUntil) {
    }

    public record Estimate(Long minutesLow, Long minutesHigh, int sampleCount) {
    }
}
