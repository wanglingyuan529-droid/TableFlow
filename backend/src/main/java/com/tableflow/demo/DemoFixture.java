package com.tableflow.demo;

import com.tableflow.domain.Restaurant.Category;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import com.tableflow.domain.Restaurant.TicketStatus;
import com.tableflow.repository.RestaurantMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "tableflow.demo-mode", havingValue = "true")
class DemoFixture {

    static final String SIMULATED_GUEST = "模拟到店";
    private final RestaurantMapper mapper;
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    DemoFixture(RestaurantMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    void reset(String scenario, Instant now) {
        DemoConfiguration.requireDemoSchema(jdbc.queryForObject("SELECT DATABASE()", String.class));
        jdbc.update("DELETE FROM command_results");
        jdbc.update("DELETE FROM allocations");
        jdbc.update("UPDATE tickets SET replaced_by = NULL WHERE replaced_by IS NOT NULL");
        jdbc.update("DELETE FROM tickets");
        jdbc.update("DELETE FROM ticket_sequences");
        jdbc.update("UPDATE dining_tables SET status = 'AVAILABLE'");

        meal(now, "C01", 5, 150, 140, 80, 76);
        meal(now, "C02", 6, 124, 112, 52, 48);
        meal(now, "C03", 5, 84, 64, null, null);
        meal(now, "C04", 5, 72, 54, null, null);
        meal(now, "C02", 6, 61, 58, 0, null);

        if ("peak".equals(scenario)) {
            meal(now, "A01", 2, 160, 157, 111, 106);
            meal(now, "A02", 2, 140, 134, 83, 79);
            meal(now, "A03", 2, 132, 123, 80, 76);
            meal(now, "A03", 1, 76, 72, 27, 21);
            meal(now, "A04", 2, 116, 110, 63, 59);
            meal(now, "A01", 2, 46, 37, null, null);
            meal(now, "A02", 2, 37, 30, null, null);
            meal(now, "A03", 1, 25, 16, null, null);
            meal(now, "A04", 2, 58, 48, 0, null);
            meal(now, "B01", 4, 36, 24, null, null);
            meal(now, "B04", 3, 92, 82, 19, 14);
            meal(now, "B05", 4, 29, 16, null, null);
            meal(now, "B06", 3, 50, 37, null, null);
            meal(now, "V01", 9, 45, 28, null, null);
            waiting(now, 2, 10, "", "");
            waiting(now, 6, 8, "STROLLER_SPACE", "WINDOW");
            waiting(now, 8, 6, "", "");
        }
    }

    private void meal(Instant now, String code, int size, int createdAgo, int seatedAgo,
                      Integer departedAgo, Integer cleanedAgo) {
        Instant seated = minutesAgo(now, seatedAgo);
        Instant departed = departedAgo == null ? null : minutesAgo(now, departedAgo);
        TicketStatus status = departed == null ? TicketStatus.DINING : TicketStatus.COMPLETED;
        Ticket ticket = sample(size, "", "", status, minutesAgo(now, createdAgo), seated, departed, code);
        Instant cleaned = cleanedAgo == null ? null : minutesAgo(now, cleanedAgo);
        jdbc.update("""
                INSERT INTO allocations (ticket_id, table_code, assigned_at, seated_at, ended_at, cleaned_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, ticket.id(), code, databaseTime(seated), databaseTime(seated),
                databaseTime(departed), databaseTime(cleaned));
        if (departed == null) {
            mapper.updateTableStatus(code, TableStatus.OCCUPIED);
        } else if (cleaned == null) {
            mapper.updateTableStatus(code, TableStatus.CLEANING);
        }
    }

    private void waiting(Instant now, int size, int createdAgo, String required, String preferred) {
        sample(size, required, preferred, TicketStatus.WAITING, minutesAgo(now, createdAgo), null, null, null);
    }

    private Ticket sample(int size, String required, String preferred, TicketStatus status,
                          Instant created, Instant seated, Instant departed, String table) {
        Category category = Category.forPartySize(size);
        LocalDate date = LocalDate.ofInstant(created, DemoClock.STORE_ZONE);
        Integer previous = mapper.sequence(date, category);
        int number = previous == null ? 1 : previous + 1;
        mapper.setSequence(date, category, number);
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Ticket ticket = new Ticket(UUID.randomUUID().toString(), date, category, number, size,
                required, preferred, SIMULATED_GUEST, token, status, created, null,
                null, seated, departed, table, null, true);
        mapper.insertTicket(ticket);
        return ticket;
    }

    static LocalDateTime databaseTime(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant minutesAgo(Instant now, int minutes) {
        return now.minusSeconds(minutes * 60L);
    }
}
