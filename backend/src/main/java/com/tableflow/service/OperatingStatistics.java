package com.tableflow.service;

import com.tableflow.domain.Restaurant.Category;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class OperatingStatistics {

    private final JdbcClient jdbc;
    private final Clock clock;

    public OperatingStatistics(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DailyReport report(LocalDate requestedDate) {
        LocalDate today = LocalDate.now(clock);
        LocalDate date = requestedDate == null ? today : requestedDate;
        if (date.isAfter(today)) {
            throw new BusinessException(400, "FUTURE_DATE", "请选择今天或更早的日期。");
        }
        if (date.isBefore(today.minusYears(5))) {
            throw new BusinessException(400, "DATE_OUT_OF_RANGE", "请选择近五年内的日期。");
        }
        Instant start = date.atStartOfDay(clock.getZone()).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(clock.getZone()).toInstant();

        List<TicketSample> tickets = jdbc.sql("""
                SELECT category, party_size, status, created_at, seated_at, hold_until, replaced_by
                FROM tickets
                WHERE (created_at >= :start AND created_at < :end)
                   OR (seated_at >= :start AND seated_at < :end)
                   OR (status = 'NO_SHOW' AND hold_until >= :start AND hold_until < :end)
                """).param("start", Timestamp.from(start)).param("end", Timestamp.from(end))
                .query((rows, index) -> new TicketSample(Category.valueOf(rows.getString("category")),
                        rows.getInt("party_size"), rows.getString("status"), instant(rows, "created_at"),
                        instant(rows, "seated_at"), instant(rows, "hold_until"),
                        rows.getString("replaced_by") != null)).list();

        int[] hourlyArrivals = new int[24];
        int[] hourlySeated = new int[24];
        Map<Category, Totals> categories = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            categories.put(category, new Totals());
        }
        Totals total = new Totals();
        for (TicketSample ticket : tickets) {
            Totals type = categories.get(ticket.category());
            boolean issuedToday = includes(ticket.createdAt(), start, end);
            if (issuedToday && ticket.partySize() > 0) {
                // A category change creates a new ticket in the queue. Chart counts tickets issued.
                hourlyArrivals[ticket.createdAt().atZone(clock.getZone()).getHour()]++;
                if ("CANCELLED".equals(ticket.status()) && !ticket.replaced()) {
                    type.cancelled++;
                    total.cancelled++;
                }
            }
            if ("NO_SHOW".equals(ticket.status()) && includes(ticket.holdUntil(), start, end)) {
                type.noShows++;
                total.noShows++;
            }
            if (includes(ticket.seatedAt(), start, end)) {
                hourlySeated[ticket.seatedAt().atZone(clock.getZone()).getHour()] += ticket.partySize();
                type.seated(ticket);
                total.seated(ticket);
            }
        }
        List<Hourly> hours = new ArrayList<>();
        for (int hour = 0; hour < 24; hour++) {
            hours.add(new Hourly(hour, hourlyArrivals[hour], hourlySeated[hour]));
        }
        List<Breakdown> breakdown = categories.entrySet().stream()
                .map(entry -> {
                    Totals value = entry.getValue();
                    return new Breakdown(entry.getKey(), value.guests, value.parties, value.minutes(),
                            value.cancelled, value.noShows);
                }).toList();
        return new DailyReport(date, total.guests, total.parties, total.minutes(), total.cancelled,
                total.noShows, List.copyOf(hours), breakdown);
    }

    private static boolean includes(Instant value, Instant start, Instant end) {
        return value != null && !value.isBefore(start) && value.isBefore(end);
    }

    private static Instant instant(ResultSet rows, String name) throws SQLException {
        Timestamp timestamp = rows.getTimestamp(name);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static final class Totals {
        int parties;
        int guests;
        int cancelled;
        int noShows;
        long waitSeconds;

        void seated(TicketSample ticket) {
            parties++;
            guests += ticket.partySize();
            waitSeconds += Math.max(0, ticket.seatedAt().getEpochSecond() - ticket.createdAt().getEpochSecond());
        }

        Double minutes() {
            return parties == 0 ? null : Math.round(waitSeconds * 10.0 / (60 * parties)) / 10.0;
        }
    }

    private record TicketSample(Category category, int partySize, String status,
                                Instant createdAt, Instant seatedAt, Instant holdUntil, boolean replaced) {
    }

    public record DailyReport(LocalDate date, int seatedGuests, int seatedParties, Double averageWaitMinutes,
                              int cancelled, int noShows, List<Hourly> hourly, List<Breakdown> categories) {
    }

    public record Hourly(int hour, int issuedParties, int seatedGuests) {
    }

    public record Breakdown(Category category, int seatedGuests, int seatedParties,
                            Double averageWaitMinutes, int cancelled, int noShows) {
    }
}
