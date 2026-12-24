package com.tableflow;

import com.tableflow.domain.Restaurant.Feature;
import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.domain.Restaurant.TicketView;
import com.tableflow.service.RestaurantService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "tableflow.demo-mode=true"
})
@EnabledIfEnvironmentVariable(named = "TABLEFLOW_DEMO_IT_DB_URL", matches = ".+")
class DemoFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @LocalServerPort
    int port;

    @Autowired
    RestaurantService restaurant;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("TABLEFLOW_DEMO_IT_DB_URL");
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/tableflow_demo_it")) {
            throw new IllegalArgumentException("演示集成测试只允许使用本机专用 tableflow_demo_it 库");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TABLEFLOW_DEMO_IT_DB_USER", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TABLEFLOW_DEMO_IT_DB_PASSWORD", ""));
    }

    @Test
    void loadsExactClassroomScenarioAndProtectsItsResetFromRetries() throws Exception {
        post("/api/staff/demo/reset", "{\"confirm\":\"wrong\",\"scenario\":\"classroom\"}", key(), 400);
        String resetKey = key();
        String classroom = "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"classroom\"}";
        JsonNode loaded = post("/api/staff/demo/reset", classroom, resetKey, 200);
        assertThat(loaded.get("enabled").asBoolean()).isTrue();
        assertThat(loaded.get("running").asBoolean()).isFalse();

        JsonNode board = get("/api/staff/board").json();
        var tables = new HashMap<String, String>();
        for (JsonNode table : board.get("tables")) {
            tables.put(table.get("code").asString(), table.get("status").asString());
        }
        assertThat(tables).containsEntry("C01", "AVAILABLE").containsEntry("C02", "CLEANING")
                .containsEntry("C03", "OCCUPIED").containsEntry("C04", "OCCUPIED");
        assertThat(board.get("tickets").size()).isEqualTo(2);
        JsonNode customer = post("/api/tickets", "{\"partySize\":5}", key(), 201);
        assertThat(customer.get("ticket").get("number").asString()).isEqualTo("C006");
        post("/api/staff/demo/reset", classroom, resetKey, 200);
        assertThat(get("/api/staff/board").json().get("tickets").size()).isEqualTo(3);

        JsonNode newReset = post("/api/staff/demo/reset", classroom, key(), 200);
        assertThat(newReset.get("serverTime")).isEqualTo(loaded.get("serverTime"));
        assertThat(get("/api/staff/board").json().get("tickets").size()).isEqualTo(2);
        assertThat(post("/api/tickets", "{\"partySize\":5}", key(), 201).get("ticket").get("number").asString())
                .isEqualTo("C006");
    }

    @Test
    void sharesVirtualClockWithReservationsAndRunsControlledArrivals() throws Exception {
        JsonNode loaded = post("/api/staff/demo/reset",
                "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"peak\"}", key(), 200);
        assertThat(loaded.get("scenario").asString()).isEqualTo("peak");
        assertThat(get("/api/screen").clockRate()).isEqualTo("0");
        Instant start = Instant.parse(loaded.get("serverTime").asString());
        JsonNode ticket = post("/api/tickets", "{\"partySize\":2}", key(), 201).get("ticket");
        // 峰值预设的 A 类候位组先占下一张空桌，验证模拟时钟下仍遵循原有排队规则。
        JsonNode board = get("/api/staff/board").json();
        JsonNode earlier = null;
        for (JsonNode queued : board.get("tickets")) {
            if (queued.get("number").asString().equals("A010")) {
                earlier = queued;
            }
        }
        assertThat(earlier).isNotNull();
        post("/api/staff/tickets/" + earlier.get("id").asString() + "/call",
                "{\"tableCode\":\"A05\"}", key(), 200);
        assertThat(get("/api/screen").json().get("calls").size()).isEqualTo(1);
        JsonNode jumped = post("/api/staff/demo/advance", "{\"minutes\":15}", key(), 200);
        assertThat(Instant.parse(jumped.get("serverTime").asString())).isEqualTo(start.plusSeconds(15 * 60L));
        Reply expired = get("/api/screen");
        assertThat(expired.json().get("calls").size()).isZero();
        assertThat(expired.clockTime()).isEqualTo(jumped.get("serverTime").asString());
        assertThat(expired.clockRate()).isEqualTo("0");

        String arrivalCommand = key();
        post("/api/staff/demo/arrivals", "{\"count\":2}", arrivalCommand, 200);
        int groups = get("/api/staff/board").json().get("tickets").size();
        post("/api/staff/demo/arrivals", "{\"count\":2}", arrivalCommand, 200);
        assertThat(get("/api/staff/board").json().get("tickets").size()).isEqualTo(groups);

        post("/api/staff/demo/control", "{\"running\":true,\"speed\":60}", key(), 200);
        assertThat(get("/api/screen").clockRate()).isEqualTo("60");
        post("/api/staff/demo/control", "{\"running\":false,\"speed\":60}", key(), 200);
        assertThat(get("/api/screen").clockRate()).isEqualTo("0");
        assertThat(ticket.get("createdAt").asString()).isEqualTo(loaded.get("serverTime").asString());
    }

    @Test
    void aSimulatedTickCleansBothSidesOfAPreviousMergeOnce() throws Exception {
        post("/api/staff/demo/reset", "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"peak\"}", key(), 200);
        String group = null;
        for (JsonNode ticket : get("/api/staff/board").json().get("tickets")) {
            if (ticket.get("number").asString().equals("D002")) {
                group = ticket.get("id").asString();
            }
        }
        assertThat(group).isNotNull();
        String path = "/api/staff/tickets/" + group;
        post(path + "/merge-call", "{\"tableCodes\":[\"B02\",\"B03\"]}", key(), 200);
        post(path + "/seat", "{}", key(), 200);
        post(path + "/depart", "{}", key(), 200);
        post("/api/staff/demo/advance", "{\"minutes\":4}", key(), 200);

        var tables = new HashMap<String, String>();
        for (JsonNode table : get("/api/staff/board").json().get("tables")) {
            tables.put(table.get("code").asString(), table.get("status").asString());
        }
        // 模拟新客可能已经使用其中一桌，但两张实体桌都已从待清台释放。
        assertThat(tables.get("B02")).isIn("AVAILABLE", "OCCUPIED");
        assertThat(tables.get("B03")).isIn("AVAILABLE", "OCCUPIED");
    }

    @Test
    void seatsSimulatedGuestWhoseFacilityRequirementWasFoldedIntoTheNote() throws Exception {
        post("/api/staff/demo/reset", "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"peak\"}", key(), 200);
        TicketView created = restaurant.issueSimulated(key(),
                new TicketInput(2, Set.of(Feature.STROLLER_SPACE), Set.of(), "模拟到店")).ticket();
        assertThat(created.note()).isEqualTo("模拟到店；有婴儿车空间");

        post("/api/staff/demo/advance", "{\"minutes\":1}", key(), 200);

        assertThat(ticketStatus(created.id())).isEqualTo("DINING");
    }

    @Test
    void keepsOrdinaryTicketsWaitingRegardlessOfTheirNotes() throws Exception {
        post("/api/staff/demo/reset", "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"classroom\"}", key(), 200);
        String customer = post("/api/tickets",
                "{\"partySize\":2,\"note\":\"模拟到店（请前台安排）\"}", key(), 201)
                .get("ticket").get("id").asString();
        String staff = post("/api/staff/tickets",
                "{\"partySize\":3,\"note\":\"模拟到店\"}", key(), 201)
                .get("ticket").get("id").asString();

        post("/api/staff/demo/advance", "{\"minutes\":1}", key(), 200);
        assertThat(ticketStatus(customer)).isEqualTo("WAITING");
        assertThat(ticketStatus(staff)).isEqualTo("WAITING");

        TicketView simulated = restaurant.issueSimulated(key(),
                new TicketInput(2, Set.of(), Set.of(), "等同伴到齐")).ticket();
        post("/api/staff/demo/advance", "{\"minutes\":39}", key(), 200);

        assertThat(ticketStatus(simulated.id())).isEqualTo("CANCELLED");
        assertThat(ticketStatus(customer)).isEqualTo("WAITING");
        assertThat(ticketStatus(staff)).isEqualTo("WAITING");
    }

    @Test
    void keepsGeneratedGuestSimulatedAfterStaffChangesTheNoteAndReissuesTheTicket() throws Exception {
        post("/api/staff/demo/reset", "{\"confirm\":\"RESET_DEMO\",\"scenario\":\"classroom\"}", key(), 200);
        post("/api/staff/demo/arrivals", "{\"count\":1}", key(), 200);
        JsonNode generated = null;
        for (JsonNode ticket : get("/api/staff/board").json().get("tickets")) {
            if (ticket.get("status").asString().equals("WAITING")) {
                generated = ticket;
                break;
            }
        }
        assertThat(generated).isNotNull();
        int newPartySize = generated.get("category").asString().equals("A") ? 8 : 2;
        String id = generated.get("id").asString();
        JsonNode replaced = write("PATCH", "/api/staff/tickets/" + id,
                """
                {"partySize":%d,"note":"靠窗优先","confirmCategoryChange":true}
                """.formatted(newPartySize), key(), 200).get("ticket");
        assertThat(replaced.get("note").asString()).isEqualTo("靠窗优先");
        assertThat(ticketStatus(id)).isEqualTo("CANCELLED");

        post("/api/staff/demo/advance", "{\"minutes\":1}", key(), 200);

        assertThat(ticketStatus(replaced.get("id").asString())).isEqualTo("DINING");
    }

    private String ticketStatus(String id) throws Exception {
        return get("/api/staff/tickets/" + id).json().get("status").asString();
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    private JsonNode post(String path, String payload, String key, int status) throws Exception {
        return write("POST", path, payload, key, status);
    }

    private JsonNode write(String method, String path, String payload, String key, int status) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json").header("Idempotency-Key", key)
                .method(method, HttpRequest.BodyPublishers.ofString(payload)).build();
        HttpResponse<String> reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(reply.statusCode()).as(reply.body()).isEqualTo(status);
        return JSON.readTree(reply.body());
    }

    private Reply get(String path) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(8)).GET().build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(reply.statusCode()).as(reply.body()).isEqualTo(200);
        return new Reply(JSON.readTree(reply.body()),
                reply.headers().firstValue("X-TableFlow-Time").orElse(null),
                reply.headers().firstValue("X-TableFlow-Clock-Rate").orElse(null));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private record Reply(JsonNode json, String clockTime, String clockRate) {
    }
}
