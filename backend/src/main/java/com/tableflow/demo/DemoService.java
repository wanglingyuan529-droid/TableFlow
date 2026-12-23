package com.tableflow.demo;

import com.tableflow.domain.Restaurant.Feature;
import com.tableflow.domain.Restaurant.TableOption;
import com.tableflow.domain.Restaurant.TableStatus;
import com.tableflow.domain.Restaurant.Ticket;
import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.domain.Restaurant.TicketStatus;
import com.tableflow.repository.RestaurantMapper;
import com.tableflow.service.BusinessException;
import com.tableflow.service.RestaurantChanged;
import com.tableflow.service.RestaurantService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
@ConditionalOnProperty(name = "tableflow.demo-mode", havingValue = "true")
public class DemoService {

    private static final Set<Integer> SPEEDS = Set.of(1, 10, 60, 120);
    private static final int ARRIVAL_INTERVAL_SECONDS = 240;
    private static final List<Integer> PARTY_SIZES = List.of(1, 2, 2, 3, 4, 4, 5, 6, 8, 9);
    private final DemoClock clock;
    private final JdbcTemplate jdbc;
    private final RestaurantMapper mapper;
    private final RestaurantService restaurant;
    private final DemoFixture fixture;
    private final ApplicationEventPublisher events;

    DemoService(DemoClock clock, JdbcTemplate jdbc, RestaurantMapper mapper, RestaurantService restaurant,
                DemoFixture fixture, ApplicationEventPublisher events) {
        this.clock = clock;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.restaurant = restaurant;
        this.fixture = fixture;
        this.events = events;
    }

    public DemoStatus status() {
        return status(clock.state());
    }

    @Transactional
    public DemoStatus reset(String key, String confirmation, String scenario) {
        if (!"RESET_DEMO".equals(confirmation)) {
            throw new BusinessException(400, "DEMO_CONFIRMATION_REQUIRED", "请确认清空演示数据并载入场景。");
        }
        String selected = scenario == null ? "classroom" : scenario;
        if (!Set.of("classroom", "peak").contains(selected)) {
            throw new BusinessException(400, "DEMO_SCENARIO", "请选择答辩主线或晚餐高峰。");
        }
        if (!start(key, "reset:" + selected)) {
            return status();
        }
        Instant start = LocalDate.now(clock.getZone()).atTime(LocalTime.of(18, 20))
                .atZone(clock.getZone()).toInstant();
        fixture.reset(selected, start);
        var next = new DemoClock.State(selected, start, clock.wallTime(), 1, false,
                start.plusSeconds(ARRIVAL_INTERVAL_SECONDS));
        persist(next, true);
        return status(next);
    }

    @Transactional
    public DemoStatus control(String key, Boolean running, Integer speed) {
        if (running == null || speed == null || !SPEEDS.contains(speed)) {
            throw new BusinessException(400, "DEMO_CONTROL", "倍率只能选择 1、10、60 或 120。");
        }
        if (!start(key, "control:" + running + ":" + speed)) {
            return status();
        }
        DemoClock.State current = requireScenario();
        Instant wall = clock.wallTime();
        var next = new DemoClock.State(current.scenario(), current.at(wall), wall, speed, running, current.nextArrival());
        persist(next, true);
        return status(next);
    }

    @Transactional
    public DemoStatus advance(String key, Integer minutes) {
        if (minutes == null || minutes < 1 || minutes > 60) {
            throw new BusinessException(400, "DEMO_ADVANCE", "请输入 1 到 60 之间的分钟数。");
        }
        if (!start(key, "advance:" + minutes)) {
            return status();
        }
        DemoClock.State current = requireScenario();
        if (current.running()) {
            throw new BusinessException(409, "DEMO_PAUSE_FIRST", "请先暂停模拟，再推进时间。");
        }
        Instant nextTime = current.virtualAnchor().plusSeconds(60L * minutes);
        Instant nextArrival = process(nextTime, current.nextArrival());
        var next = new DemoClock.State(current.scenario(), nextTime, clock.wallTime(), current.speed(), false, nextArrival);
        persist(next, true);
        return status(next);
    }

    @Transactional
    public DemoStatus arrivals(String key, Integer count) {
        if (count == null || count < 1 || count > 12) {
            throw new BusinessException(400, "DEMO_ARRIVALS", "每次可生成 1 到 12 组顾客。");
        }
        if (!start(key, "arrivals:" + count)) {
            return status();
        }
        requireScenario();
        clock.at(clock.instant(), () -> {
            for (int index = 0; index < count; index++) {
                generateGuest();
            }
            return null;
        });
        return status();
    }

    @Scheduled(fixedDelay = 650)
    @Transactional
    public void tick() {
        mapper.lockWrites();
        DemoClock.State current = clock.state();
        if (!current.running()) {
            return;
        }
        Instant nextArrival = process(current.at(clock.wallTime()), current.nextArrival());
        if (!nextArrival.equals(current.nextArrival())) {
            persist(current.withNextArrival(nextArrival), false);
        }
    }

    private Instant process(Instant now, Instant arrival) {
        return clock.at(now, () -> {
            restaurant.expireReservations();
            cleanReadyTables(now);
            List<Ticket> active = mapper.activeTickets();
            for (Ticket ticket : active) {
                if (ticket.status() == TicketStatus.DINING
                        && ticket.seatedAt().plusSeconds(60L * mealDuration(ticket.partySize())).isBefore(now)) {
                    restaurant.depart(ticket.id(), requestKey());
                }
            }
            // 单步和自动模拟均按虚拟时钟产生客流。重启后补到最多 12 组，避免一次涌入大量候位。
            int generated = 0;
            Instant next = arrival;
            while (!next.isAfter(now) && generated < 12) {
                Instant issuedAt = next;
                clock.at(issuedAt, () -> {
                    generateGuest();
                    return null;
                });
                next = next.plusSeconds(ARRIVAL_INTERVAL_SECONDS);
                generated++;
            }
            if (!next.isAfter(now)) {
                next = now.plusSeconds(ARRIVAL_INTERVAL_SECONDS);
            }
            seatSimulatedGuests(now);
            return next;
        });
    }

    private void cleanReadyTables(Instant now) {
        List<String> ready = jdbc.queryForList("""
                SELECT dining_tables.code
                FROM dining_tables
                JOIN allocations ON allocations.table_code = dining_tables.code
                WHERE dining_tables.status = 'CLEANING' AND allocations.seated_at IS NOT NULL
                  AND allocations.ended_at IS NOT NULL AND allocations.cleaned_at IS NULL
                GROUP BY dining_tables.code
                HAVING MAX(allocations.ended_at) <= ?
                """, String.class, DemoFixture.databaseTime(now.minusSeconds(240)));
        for (String code : ready) {
            if (mapper.table(code).status() == TableStatus.CLEANING) {
                restaurant.clean(code, requestKey());
            }
        }
    }

    private void seatSimulatedGuests(Instant now) {
        for (Ticket ticket : mapper.activeTickets()) {
            // 设施需求（如婴儿车）会被 normalize 拼进备注，形如“模拟到店；有婴儿车空间”，所以按前缀识别。
            if (ticket.status() != TicketStatus.WAITING || !ticket.note().startsWith(DemoFixture.SIMULATED_GUEST)) {
                continue;
            }
            if (ticket.createdAt().plusSeconds(38 * 60L).isBefore(now)) {
                restaurant.cancel(ticket.id(), null, requestKey());
                continue;
            }
            List<TableOption> choices = restaurant.options(ticket.id()).recommended();
            if (!choices.isEmpty()) {
                restaurant.seat(ticket.id(), choices.getFirst().table().code(), requestKey());
            }
        }
    }

    private void generateGuest() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int size = PARTY_SIZES.get(random.nextInt(PARTY_SIZES.size()));
        Set<Feature> required = size <= 6 && random.nextInt(6) == 0 ? Set.of(Feature.STROLLER_SPACE) : Set.of();
        Set<Feature> preferred = random.nextInt(3) == 0 ? Set.of(Feature.WINDOW) : Set.of();
        restaurant.issue(requestKey(), new TicketInput(size, required, preferred, DemoFixture.SIMULATED_GUEST));
    }

    private int mealDuration(int partySize) {
        return 43 + partySize * 4;
    }

    private boolean start(String key, String operation) {
        UUID id;
        try {
            id = UUID.fromString(key);
            if (!id.toString().equalsIgnoreCase(key)) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException | NullPointerException malformed) {
            throw new BusinessException(400, "INVALID_REQUEST_KEY", "Idempotency-Key 必须是 UUID。");
        }
        mapper.lockWrites();
        String normalized = id.toString();
        List<String> previous = jdbc.queryForList("SELECT operation FROM demo_requests WHERE request_id = ?",
                String.class, normalized);
        if (previous.isEmpty()) {
            jdbc.update("INSERT INTO demo_requests (request_id, operation) VALUES (?, ?)", normalized, operation);
            return true;
        }
        if (!operation.equals(previous.getFirst())) {
            throw new BusinessException(409, "REQUEST_KEY_REUSED", "该请求编号已用于另一项操作。");
        }
        return false;
    }

    private DemoClock.State requireScenario() {
        DemoClock.State current = clock.state();
        if (current.scenario() == null) {
            throw new BusinessException(409, "DEMO_SCENARIO_REQUIRED", "请先载入一个演示场景。");
        }
        return current;
    }

    private void persist(DemoClock.State next, boolean refresh) {
        jdbc.update("""
                INSERT INTO demo_state (id, scenario, virtual_anchor, wall_anchor, speed, running, next_arrival)
                VALUES (1, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE scenario = ?, virtual_anchor = ?, wall_anchor = ?,
                    speed = ?, running = ?, next_arrival = ?
                """, next.scenario(), DemoFixture.databaseTime(next.virtualAnchor()),
                DemoFixture.databaseTime(next.wallAnchor()), next.speed(), next.running(), DemoFixture.databaseTime(next.nextArrival()),
                next.scenario(), DemoFixture.databaseTime(next.virtualAnchor()), DemoFixture.databaseTime(next.wallAnchor()),
                next.speed(), next.running(), DemoFixture.databaseTime(next.nextArrival()));
        if (refresh) {
            events.publishEvent(new RestaurantChanged());
        }
    }

    private DemoStatus status(DemoClock.State state) {
        return new DemoStatus(true, state.scenario(), state.at(clock.wallTime()), state.speed(), state.running());
    }

    private static String requestKey() {
        return UUID.randomUUID().toString();
    }

    public record DemoStatus(boolean enabled, String scenario, Instant serverTime, int speed, boolean running) {
    }
}
