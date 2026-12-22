package com.tableflow;

import com.tableflow.domain.Restaurant.TicketInput;
import com.tableflow.service.RestaurantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "tableflow.hold-seconds=180", "tableflow.expire-interval-ms=50"
})
@EnabledIfEnvironmentVariable(named = "TABLEFLOW_IT_DB_URL", matches = ".+")
class RestaurantFlowTest {

    private static final Instant BEFORE_MIDNIGHT = Instant.parse("2026-12-18T15:59:59Z");
    private static final String STAFF_TICKETS = "/api/staff/tickets";
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    TestClock clock;

    @Autowired
    RestaurantService restaurant;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = System.getenv("TABLEFLOW_IT_DB_URL");
        if (!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/tableflow_it")) {
            throw new IllegalArgumentException("集成测试只允许使用本机专用 tableflow_it 库");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("TABLEFLOW_IT_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TABLEFLOW_IT_DB_PASSWORD", ""));
    }

    @BeforeEach
    void resetTestDatabase() {
        clock.set(BEFORE_MIDNIGHT);
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM restaurant_write_lock WHERE id = 1 FOR UPDATE", Integer.class);
            jdbc.update("DELETE FROM command_results");
            jdbc.update("DELETE FROM allocations");
            jdbc.update("UPDATE tickets SET replaced_by = NULL");
            jdbc.update("DELETE FROM tickets");
            jdbc.update("DELETE FROM ticket_sequences");
            jdbc.update("UPDATE dining_tables SET status = 'AVAILABLE'");
        });
    }

    @Test
    void completesManualFlowAndPublishesOnlyCallDetailsToScreen() throws Exception {
        clock.set(BEFORE_MIDNIGHT.plusNanos(123_456_789));
        JsonNode setup = post(STAFF_TICKETS + "/direct-seat",
                """
                {"ticket":{"partySize":5},"tableCode":"C02"}
                """).expect(201).get("ticket");
        post(ticketPath(setup, "depart"), null).expect(200);
        post(tablePath("C03", "disable"), null).expect(200);
        post(tablePath("C04", "disable"), null).expect(200);

        JsonNode issued = post("/api/tickets", """
                {"partySize":5,"note":"需要向迎宾员说明的备注"}
                """).expect(201);
        JsonNode ticket = issued.get("ticket");
        assertThat(ticket.get("number").asString()).isEqualTo("C002");
        JsonNode board = get("/api/staff/board", null).expect(200);
        assertThat(board.get("tables").size()).isEqualTo(20);
        assertThat(board.get("tickets").size()).isEqualTo(1);
        assertThat(recommended(ticket).get(0).get("table").get("code").asString()).isEqualTo("C01");

        String token = issued.get("accessToken").asString();
        JsonNode needs = request("PATCH", "/api/tickets/" + id(ticket),
                """
                {"partySize":5,"required":["STROLLER_SPACE"],"preferred":["WINDOW"],"note":"私密备注"}
                """, token, key()).expect(200).get("ticket");
        assertThat(needs.get("id").asString()).isEqualTo(id(ticket));
        assertThat(needs.get("note").asString()).contains("婴儿车");
        assertThat(needs.get("required").size()).isZero();
        assertThat(recommended(ticket).get(0).get("table").get("code").asString()).isEqualTo("C01");
        String progressKey = get("/api/tickets/" + id(ticket) + "/tracking", token).expect(200).get("key").asString();
        assertThat(progressKey).isNotEqualTo(token);
        Reply progress = get("/api/progress/" + id(ticket), progressKey);
        assertThat(progress.expect(200).get("number").asString()).isEqualTo("C002");
        assertThat(progress.raw()).doesNotContain("私密备注", token);
        get("/api/tickets/" + id(ticket), progressKey).expect(404);
        get("/api/progress/" + id(ticket), token).expect(404);

        assertThat(post(tablePath("C02", "clean"), null).expect(200).get("status").asString()).isEqualTo("AVAILABLE");
        assertThat(recommended(ticket).get(0).get("table").get("code").asString()).isEqualTo("C02");
        String callKey = key();
        JsonNode called = request("POST", ticketPath(ticket, "call"),
                "{\"tableCode\":\"C02\"}", null, callKey).expect(200);
        assertThat(called.get("status").asString()).isEqualTo("CALLED");
        assertThat(get("/api/tickets/" + id(ticket), token).expect(200).get("holdUntil"))
                .isEqualTo(called.get("holdUntil"));
        String screen = get("/api/screen", null).raw();
        assertThat(screen).contains("C002").doesNotContain("私密备注", token, "accessToken");
        assertThat(request("POST", ticketPath(ticket, "call"),
                "{\"tableCode\":\"C02\"}", null, callKey).expect(200).get("holdUntil"))
                .isEqualTo(called.get("holdUntil"));

        String confirmKey = key();
        JsonNode seated = request("POST", ticketPath(ticket, "seat"), null, null, confirmKey).expect(200);
        assertThat(seated.get("status").asString()).isEqualTo("DINING");
        assertThat(request("POST", ticketPath(ticket, "seat"), null, null, confirmKey).expect(200).get("seatedAt"))
                .isEqualTo(seated.get("seatedAt"));
        assertThat(get("/api/screen", null).expect(200).get("calls").size()).isZero();
        assertThat(post(ticketPath(ticket, "depart"), null).expect(200).get("status").asString()).isEqualTo("COMPLETED");

        JsonNode next = issue(5);
        assertThat(post(ticketPath(next, "call"), "{\"tableCode\":\"C02\"}").expect(409).get("code").asString())
                .isEqualTo("TABLE_UNAVAILABLE");
        post(tablePath("C02", "clean"), null).expect(200);
        post(ticketPath(next, "call"), "{\"tableCode\":\"C02\"}").expect(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE cleaned_at IS NOT NULL", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void mergeCallAndMovePreserveBothTableStatesAndOriginalSeatingTime() throws Exception {
        JsonNode privateRoom = post(STAFF_TICKETS + "/direct-seat",
                "{\"ticket\":{\"partySize\":9},\"tableCode\":\"V01\"}").expect(201).get("ticket");
        JsonNode smaller = issue(4);
        clock.set(BEFORE_MIDNIGHT.plusSeconds(1));
        JsonNode group = issue(8);

        String tables = "{\"tableCodes\":[\"B02\",\"B03\"]}";
        JsonNode withheld = post(ticketPath(group, "merge-call"), tables).expect(409);
        assertThat(withheld.get("details").get("number").asString()).isEqualTo(smaller.get("number").asString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE active_table_code IN ('B02', 'B03')",
                Integer.class)).isZero();
        post(ticketPath(smaller, "cancel"), null).expect(200);
        post(ticketPath(group, "merge-call"), "{\"tableCodes\":[\"A01\",\"B04\"]}").expect(409);

        String key = key();
        JsonNode called = request("POST", ticketPath(group, "merge-call"), tables, null, key).expect(200);
        assertThat(called.get("tableCodes").toString()).isEqualTo("[\"B02\",\"B03\"]");
        assertThat(request("POST", ticketPath(group, "merge-call"), tables, null, key).expect(200)).isEqualTo(called);
        assertThat(get("/api/screen", null).expect(200).get("calls").get(0).get("tableCodes"))
                .isEqualTo(called.get("tableCodes"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B03') AND status = 'RESERVED'",
                Integer.class)).isEqualTo(2);

        JsonNode seated = post(ticketPath(group, "seat"), "{\"tableCode\":\"B03\"}").expect(200);
        assertThat(seated.get("status").asString()).isEqualTo("DINING");
        post(ticketPath(group, "move"), "{\"tableCode\":\"V01\"}").expect(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B03') AND status = 'OCCUPIED'",
                Integer.class)).isEqualTo(2);

        clock.set(BEFORE_MIDNIGHT.plusSeconds(25));
        post(ticketPath(privateRoom, "depart"), null).expect(200);
        post(tablePath("V01", "clean"), null).expect(200);
        JsonNode moved = post(ticketPath(group, "move"), "{\"tableCode\":\"V01\"}").expect(200);
        assertThat(moved.get("seatedAt")).isEqualTo(seated.get("seatedAt"));
        assertThat(moved.get("tableCodes").toString()).isEqualTo("[\"V01\"]");
        assertThat(get("/api/staff/board", null).expect(200).get("linkedTables").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B03') AND status = 'CLEANING'",
                Integer.class)).isEqualTo(2);

        String originalGroup = mergeGroupPath();
        assertThat(post(originalGroup + "/split-all", null).status()).isEqualTo(204);
        assertThat(get(STAFF_TICKETS + "/" + id(group), null).expect(200)).isEqualTo(moved);
        assertThat(get("/api/staff/board", null).expect(200).get("linkedTables").size()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B03') AND status = 'AVAILABLE'",
                Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE merge_group IS NOT NULL AND cleaned_at IS NOT NULL",
                Integer.class)).isEqualTo(2);
    }

    @Test
    void mergeCancellationAndExpirationReleaseBothTables() throws Exception {
        post(tablePath("V01", "disable"), null).expect(200);
        JsonNode first = issue(7);
        String tables = "{\"tableCodes\":[\"B02\",\"B05\",\"A01\"]}";
        post(ticketPath(first, "merge-call"), tables).expect(200);
        post(ticketPath(first, "cancel"), null).expect(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B05', 'A01') AND status = 'AVAILABLE'",
                Integer.class)).isEqualTo(3);

        JsonNode second = issue(8);
        post(ticketPath(second, "merge-call"), tables).expect(200);
        clock.set(BEFORE_MIDNIGHT.plusSeconds(181));
        restaurant.expireReservations();
        assertThat(get(STAFF_TICKETS + "/" + id(second), null).expect(200).get("status").asString())
                .isEqualTo("NO_SHOW");
        assertThat(get("/api/staff/board", null).expect(200).get("linkedTables").size()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('B02', 'B05', 'A01') AND status = 'AVAILABLE'",
                Integer.class)).isEqualTo(3);
    }

    @Test
    void mergesThreeNonAdjacentTablesAtomicallyAndCleansFromAnyMember() throws Exception {
        JsonNode group = issue(10);
        String route = ticketPath(group, "merge-call");
        post(route, "{\"tableCodes\":[\"B04\",\"B04\"]}").expect(400);
        post(route, "{\"tableCodes\":[\"A01\",\"B04\"]}").expect(409);
        String tables = "{\"tableCodes\":[\"B07\",\"A01\",\"B04\"]}";
        post(tablePath("B07", "disable"), null).expect(200);
        post(route, tables).expect(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE ended_at IS NULL", Integer.class)).isZero();
        post(tablePath("B07", "enable"), null).expect(200);

        JsonNode called = post(route, tables).expect(200);
        assertThat(called.get("tableCodes").toString()).isEqualTo("[\"A01\",\"B04\",\"B07\"]");
        assertThat(get("/api/staff/board", null).expect(200).get("linkedTables").size()).isEqualTo(2);
        post(ticketPath(group, "seat"), "{\"tableCode\":\"B07\"}").expect(200);
        post(ticketPath(group, "depart"), null).expect(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE status = 'CLEANING'", Integer.class))
                .isEqualTo(3);
        post(tablePath("B04", "clean"), null).expect(200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE status = 'AVAILABLE'", Integer.class))
                .isEqualTo(20);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE cleaned_at IS NOT NULL", Integer.class))
                .isEqualTo(3);
    }

    @Test
    void releasesSelectedTablesAndKeepsTheSamePartyDiningOnTheRemainder() throws Exception {
        JsonNode group = issue(7);
        post(ticketPath(group, "merge-call"), "{\"tableCodes\":[\"A01\",\"B04\",\"B07\"]}").expect(200);
        String groupPath = mergeGroupPath();
        String route = groupPath + "/split-tables";
        String firstRelease = "{\"tableCodes\":[\"A01\"]}";
        post(route, firstRelease).expect(409);
        assertThat(post(groupPath + "/split-all", null).expect(409).get("code").asString())
                .isEqualTo("MERGE_NOT_READY_TO_CLEAN");
        JsonNode seated = post(ticketPath(group, "seat"), null).expect(200);
        clock.set(BEFORE_MIDNIGHT.plusSeconds(40));

        post(route, "{\"tableCodes\":[]}").expect(400);
        post(route, "{\"tableCodes\":[\"A01\",\"A01\"]}").expect(400);
        post(route, "{\"tableCodes\":[\"A01\",\"B10\"]}").expect(409);
        post(route, "{\"tableCodes\":[\"A01\",\"B04\",\"B07\"]}").expect(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE active_ticket_id = ?",
                Integer.class, id(group))).isEqualTo(3);

        String requestId = key();
        JsonNode afterFirst = request("POST", route, firstRelease, null, requestId).expect(200);
        assertThat(afterFirst.get("tableCodes").toString()).isEqualTo("[\"B04\",\"B07\"]");
        assertThat(afterFirst.get("tableCode").asString()).isEqualTo("B04");
        assertThat(afterFirst.get("status").asString()).isEqualTo("DINING");
        assertThat(afterFirst.get("number")).isEqualTo(seated.get("number"));
        assertThat(afterFirst.get("partySize")).isEqualTo(seated.get("partySize"));
        assertThat(afterFirst.get("seatedAt")).isEqualTo(seated.get("seatedAt"));
        JsonNode board = get("/api/staff/board", null).expect(200);
        assertThat(board.get("mergeGroups").get(0).get("tableCodes")).isEqualTo(afterFirst.get("tableCodes"));
        assertThat(mergeGroupPath()).isEqualTo(groupPath);
        assertThat(board.get("linkedTables").toString()).isEqualTo("[{\"first\":\"B04\",\"second\":\"B07\"}]");

        JsonNode newParty = issue(2);
        post(ticketPath(newParty, "call"), "{\"tableCode\":\"A01\"}").expect(200);
        assertThat(request("POST", route, firstRelease, null, requestId).expect(200)).isEqualTo(afterFirst);
        post(route, "{\"tableCodes\":[\"A01\",\"B04\"]}").expect(409);
        assertThat(jdbc.queryForObject("SELECT active_ticket_id FROM allocations WHERE active_table_code = 'A01'",
                String.class)).isEqualTo(id(newParty));

        String secondRelease = "{\"tableCodes\":[\"B04\"]}";
        assertThat(race(route, secondRelease, route, secondRelease).stream().map(Reply::status).toList())
                .containsExactlyInAnyOrder(200, 409);
        JsonNode single = get(STAFF_TICKETS + "/" + id(group), null).expect(200);
        assertThat(single.get("tableCodes").toString()).isEqualTo("[\"B07\"]");
        assertThat(single.get("seatedAt")).isEqualTo(seated.get("seatedAt"));
        assertThat(single.get("status").asString()).isEqualTo("DINING");
        board = get("/api/staff/board", null).expect(200);
        assertThat(board.get("mergeGroups").size()).isZero();
        assertThat(board.get("linkedTables").size()).isZero();
        post(groupPath + "/split-all", null).expect(409);
        post(ticketPath(group, "depart"), null).expect(200);
        assertThat(post(tablePath("B07", "clean"), null).expect(200).get("status").asString()).isEqualTo("AVAILABLE");
    }

    @Test
    void splitsAllRemainingTablesWithoutReleasingPreviouslyReassignedTables() throws Exception {
        JsonNode group = issue(7);
        post(ticketPath(group, "merge-call"), "{\"tableCodes\":[\"A01\",\"A02\",\"B04\",\"B07\"]}").expect(200);
        post(ticketPath(group, "seat"), null).expect(200);
        String groupPath = mergeGroupPath();
        JsonNode dining = post(groupPath + "/split-tables", "{\"tableCodes\":[\"A01\",\"A02\"]}").expect(200);
        assertThat(dining.get("tableCodes").toString()).isEqualTo("[\"B04\",\"B07\"]");
        JsonNode newParty = post(STAFF_TICKETS + "/direct-seat",
                "{\"ticket\":{\"partySize\":2},\"tableCode\":\"A02\"}").expect(201).get("ticket");

        String requestId = key();
        String route = groupPath + "/split-all";
        assertThat(request("POST", route, null, null, requestId).status()).isEqualTo(204);
        assertThat(request("POST", route, null, null, requestId).status()).isEqualTo(204);
        post(route, null).expect(409);
        JsonNode completed = get(STAFF_TICKETS + "/" + id(group), null).expect(200);
        assertThat(completed.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("seatedAt")).isEqualTo(dining.get("seatedAt"));
        assertThat(completed.get("departedAt").isNull()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dining_tables WHERE code IN ('A01', 'B04', 'B07') AND status = 'AVAILABLE'",
                Integer.class)).isEqualTo(3);
        assertThat(get(STAFF_TICKETS + "/" + id(newParty), null).expect(200)).isEqualTo(newParty);
    }

    @Test
    void rejectsInvalidPartySizesAndAllocatesNumbersWithConcurrentRequests() throws Exception {
        for (String invalid : List.of("0", "11", "4.5", "4.0", "\"4\"", "null")) {
            post("/api/tickets", "{\"partySize\":" + invalid + "}").expect(400);
        }
        int[] sizes = {1, 2, 3, 4, 5, 6, 7, 10};
        for (int index = 0; index < sizes.length; index++) {
            String expected = "" + (char) ('A' + index / 2) + "00" + (index % 2 + 1);
            assertThat(issue(sizes[index]).get("number").asString()).isEqualTo(expected);
        }
        String shared = key();
        Reply first = request("POST", "/api/tickets", "{\"partySize\":2}", null, shared);
        Reply retry = request("POST", "/api/tickets", "{\"partySize\":2}", null, shared);
        assertThat(first.expect(201)).isEqualTo(retry.expect(201));
        request("POST", "/api/tickets", "{\"partySize\":1}", null, shared).expect(409);

        List<CompletableFuture<Reply>> parallel = List.of(
                asyncPost("/api/tickets", "{\"partySize\":2}"),
                asyncPost(STAFF_TICKETS, "{\"partySize\":2}"),
                asyncPost("/api/tickets", "{\"partySize\":2}"));
        Set<String> numbers = new HashSet<>();
        for (CompletableFuture<Reply> pending : parallel) {
            numbers.add(pending.join().expect(201).get("ticket").get("number").asString());
        }
        assertThat(numbers).containsExactlyInAnyOrder("A004", "A005", "A006");
    }

    @Test
    void prefersFirstCompatiblePartyAndKeepsPreferencesOptional() throws Exception {
        JsonNode earlier = post(STAFF_TICKETS, """
                {"partySize":5,"required":["STROLLER_SPACE"]}
                """).expect(201).get("ticket");
        JsonNode later = issue(5);
        assertThat(later.get("aheadCount").asInt()).isEqualTo(1);
        assertThat(recommended(later).size()).isZero();
        JsonNode blocked = post(ticketPath(later, "call"), "{\"tableCode\":\"C02\"}").expect(409);
        assertThat(blocked.get("details").get("number").asString()).isEqualTo("C001");
        request("PATCH", STAFF_TICKETS + "/" + id(earlier),
                "{\"partySize\":5,\"required\":[\"QUIET\",\"WINDOW\"],\"note\":\"婴儿车\"}", null, key()).expect(200);
        assertThat(recommended(earlier).get(0).get("table").get("code").asString()).isEqualTo("C02");
        assertThat(post(ticketPath(later, "call"), "{\"tableCode\":\"C01\"}")
                .expect(409).get("code").asString()).isEqualTo("EARLIER_TICKET");
        post(ticketPath(earlier, "call"), "{\"tableCode\":\"C01\"}").expect(200);
        post(ticketPath(later, "call"), "{\"tableCode\":\"C02\"}").expect(200);
    }

    @Test
    void reissuesOnlyOnConfirmedCategoryChangeAndRequiresTheOriginalBearerOnRetries() throws Exception {
        JsonNode existingC = issue(5);
        JsonNode original = post("/api/tickets", "{\"partySize\":4}").expect(201);
        String path = "/api/tickets/" + id(original.get("ticket"));
        String token = original.get("accessToken").asString();
        get(path, null).expect(404);
        get(path, "invalid").expect(404);
        String requestKey = key();
        request("PATCH", path, "{\"partySize\":5}", token, requestKey).expect(409);
        String confirm = "{\"partySize\":5,\"confirmCategoryChange\":true}";
        JsonNode replacement = request("PATCH", path, confirm, token, requestKey).expect(200);
        assertThat(replacement.get("ticket").get("number").asString()).isEqualTo("C002");
        assertThat(replacement.get("ticket").get("aheadCount").asInt()).isEqualTo(1);
        assertThat(get(path, token).expect(200).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(get(path + "/replacement", token).expect(200)).isEqualTo(replacement);
        get(path + "/replacement", "invalid").expect(404);
        assertThat(request("PATCH", path, confirm, token, requestKey).expect(200)).isEqualTo(replacement);
        request("PATCH", path, confirm, "invalid", requestKey).expect(404);
        request("POST", "/api/tickets/" + id(existingC) + "/cancel", null, token, key()).expect(404);
    }

    @Test
    void serializesRacesOnTablesAndTicketsWithNoPartialAllocations() throws Exception {
        JsonNode first = issue(2);
        JsonNode second = issue(2);
        List<Reply> sameTable = race(ticketPath(first, "call"), "{\"tableCode\":\"A01\"}",
                ticketPath(second, "call"), "{\"tableCode\":\"A01\"}");
        assertThat(sameTable.stream().map(Reply::status).toList()).containsExactlyInAnyOrder(200, 409);
        List<Reply> sameTicket = race(ticketPath(second, "call"), "{\"tableCode\":\"A02\"}",
                ticketPath(second, "call"), "{\"tableCode\":\"A03\"}");
        assertThat(sameTicket.stream().map(Reply::status).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM allocations WHERE ended_at IS NULL", Integer.class))
                .isEqualTo(2);

        JsonNode dining = issue(2);
        post(ticketPath(dining, "seat"), "{\"tableCode\":\"A04\"}").expect(200);
        int ticketsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM tickets", Integer.class);
        post(STAFF_TICKETS + "/direct-seat",
                "{\"ticket\":{\"partySize\":2},\"tableCode\":\"A04\"}").expect(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tickets", Integer.class)).isEqualTo(ticketsBefore);
    }

    @Test
    void expiresReservationsWithoutExtendingDeadlineAndKeepsPastAndPresentNumbersDistinct() throws Exception {
        JsonNode original = issue(3);
        JsonNode called = post(ticketPath(original, "call"), "{\"tableCode\":\"B01\"}").expect(200);
        clock.set(BEFORE_MIDNIGHT.plusSeconds(1));
        JsonNode nextDay = issue(4);
        assertThat(nextDay.get("number").asString()).isEqualTo(original.get("number").asString());
        assertThat(nextDay.get("businessDate").asString()).isEqualTo("2026-12-19");
        assertThat(id(nextDay)).isNotEqualTo(id(original));
        JsonNode recalled = post(ticketPath(original, "recall"), null).expect(200);
        assertThat(recalled.get("holdUntil")).isEqualTo(called.get("holdUntil"));
        assertThat(recalled.get("calledAt")).isNotEqualTo(called.get("calledAt"));

        clock.set(BEFORE_MIDNIGHT.plusSeconds(180));
        assertThat(post(ticketPath(original, "seat"), null).expect(409).get("code").asString()).isEqualTo("CALL_EXPIRED");
        String statusPath = STAFF_TICKETS + "/" + id(original);
        long limit = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        String state;
        do {
            state = get(statusPath, null).expect(200).get("status").asString();
            if ("NO_SHOW".equals(state)) {
                break;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < limit);
        assertThat(state).isEqualTo("NO_SHOW");
        post(ticketPath(nextDay, "call"), "{\"tableCode\":\"B01\"}").expect(200);
        JsonNode returned = post(ticketPath(original, "requeue"), null).expect(201).get("ticket");
        assertThat(returned.get("number").asString()).isEqualTo("B002");
        post(ticketPath(original, "requeue"), null).expect(409);
    }

    @Test
    void eventsExposeOnlyCommittedInvalidationsAndReconnectWithFreshReady() throws Exception {
        HttpRequest subscription = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/events"))
                .header("Accept", "text/event-stream").timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<InputStream> events = http.send(subscription, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(events.statusCode()).isEqualTo(200);
        var lines = new LinkedBlockingQueue<String>();
        try (InputStream bodyStream = events.body()) {
            Thread.ofVirtual().start(() -> {
                try (var reader = new BufferedReader(new InputStreamReader(bodyStream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        lines.add(line);
                    }
                } catch (IOException disconnected) {
                    // The test can close the stream during a pending read.
                }
            });
            assertThat(lines.poll(5, TimeUnit.SECONDS)).isEqualTo("event:ready");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).isEqualTo("retry:1000");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).matches("data: ?\\{\\}");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).isEmpty();

            // Drain signals from any separate test that committed just before subscription.
            while (lines.poll(350, TimeUnit.MILLISECONDS) != null) {
                // No mutations happen in this test before the stream is ready.
            }
            transactions.executeWithoutResult(status -> {
                restaurant.issue(key(), new TicketInput(2, null, null, "未提交的备注"));
                status.setRollbackOnly();
            });
            assertThat(lines.poll(350, TimeUnit.MILLISECONDS)).isNull();

            String requestId = key();
            String body = "{\"partySize\":5,\"note\":\"私密备注\"}";
            JsonNode issued = request("POST", "/api/tickets", body, null, requestId).expect(201);
            assertThat(lines.poll(2, TimeUnit.SECONDS)).isEqualTo("event:changed");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).matches("data: ?\\{\\}");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).isEmpty();
            assertThat(get("/api/screen", null).expect(200).path("waitingCounts").path("C").asInt()).isEqualTo(1);

            request("POST", "/api/tickets", body, null, requestId).expect(201);
            assertThat(lines.poll(350, TimeUnit.MILLISECONDS)).isNull();
            post(ticketPath(issued.get("ticket"), "call"), "{\"tableCode\":\"C02\"}").expect(200);
            assertThat(lines.poll(2, TimeUnit.SECONDS)).isEqualTo("event:changed");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).matches("data: ?\\{\\}");
            assertThat(lines.poll(1, TimeUnit.SECONDS)).isEmpty();
        }

        HttpResponse<InputStream> reconnected = http.send(subscription, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream bodyStream = reconnected.body()) {
            var reader = new BufferedReader(new InputStreamReader(bodyStream, StandardCharsets.UTF_8));
            assertThat(reader.readLine()).isEqualTo("event:ready");
            assertThat(get("/api/screen", null).expect(200).path("calls").path(0).path("number").asString())
                    .isEqualTo("C001");
            assertThat(reader.readLine()).isEqualTo("retry:1000");
            assertThat(reader.readLine()).matches("data: ?\\{\\}");
            assertThat(reader.readLine()).isEmpty();
            clock.set(BEFORE_MIDNIGHT.plusSeconds(180));
            CompletableFuture<String> expiry = CompletableFuture.supplyAsync(() -> {
                try {
                    return reader.readLine();
                } catch (IOException failed) {
                    throw new UncheckedIOException(failed);
                }
            });
            assertThat(expiry.get(2, TimeUnit.SECONDS)).isEqualTo("event:changed");
            assertThat(get("/api/screen", null).expect(200).path("calls").size()).isZero();
        }
    }

    @Test
    void reportsServedGuestsAndOnlyEstimatesWaitWhenThereIsEnoughHistory() throws Exception {
        Instant start = BEFORE_MIDNIGHT.minusSeconds(21_600);
        clock.set(start);
        JsonNode draft = post("/api/tickets", "{\"partySize\":2}").expect(201);
        String ticketPath = "/api/tickets/" + id(draft.get("ticket"));
        String visitorToken = draft.get("accessToken").asString();
        assertThat(get(ticketPath + "/estimate", visitorToken).expect(200).get("minutesLow").isNull()).isTrue();
        get(ticketPath + "/estimate", "wrong-token").expect(404);
        request("POST", ticketPath + "/cancel", null, visitorToken, key()).expect(200);

        for (int shift = 0; shift < 5; shift++) {
            Instant arrival = start.plusSeconds(shift * 3600L);
            clock.set(arrival);
            JsonNode party = issue(2);
            clock.set(arrival.plusSeconds(10 * 60));
            post(ticketPath(party, "seat"), "{\"tableCode\":\"A01\"}").expect(200);
            clock.set(arrival.plusSeconds(45 * 60));
            post(ticketPath(party, "depart"), null).expect(200);
            clock.set(arrival.plusSeconds(50 * 60));
            post(tablePath("A01", "clean"), null).expect(200);
        }
        JsonNode waiting = post("/api/tickets", "{\"partySize\":2}").expect(201);
        JsonNode estimate = get("/api/tickets/" + id(waiting.get("ticket")) + "/estimate",
                waiting.get("accessToken").asString()).expect(200);
        assertThat(estimate.get("sampleCount").asInt()).isEqualTo(5);
        assertThat(estimate.get("minutesLow").asInt()).isZero();
        assertThat(estimate.get("minutesHigh").asInt()).isEqualTo(5);

        JsonNode report = get("/api/staff/statistics?date=2026-12-18", null).expect(200);
        assertThat(report.get("seatedGuests").asInt()).isEqualTo(10);
        assertThat(report.get("seatedParties").asInt()).isEqualTo(5);
        assertThat(report.get("averageWaitMinutes").asDouble()).isEqualTo(10);
        assertThat(report.get("cancelled").asInt()).isEqualTo(1);
        assertThat(report.get("hourly").size()).isEqualTo(24);
        get("/api/staff/statistics?date=2026-12-19", null).expect(400);
    }

    private JsonNode issue(int people) throws Exception {
        return post(STAFF_TICKETS, "{\"partySize\":" + people + "}").expect(201).get("ticket");
    }

    private JsonNode recommended(JsonNode ticket) throws Exception {
        return get(ticketPath(ticket, "table-options"), null).expect(200).get("recommended");
    }

    private String id(JsonNode ticket) {
        return ticket.get("id").asString();
    }

    private String ticketPath(JsonNode ticket, String action) {
        return STAFF_TICKETS + "/" + id(ticket) + "/" + action;
    }

    private String tablePath(String table, String action) {
        return "/api/staff/tables/" + table + "/" + action;
    }

    private String mergeGroupPath() throws Exception {
        JsonNode group = get("/api/staff/board", null).expect(200).get("mergeGroups").get(0);
        return "/api/staff/merge-groups/" + group.get("id").asString();
    }

    private List<Reply> race(String firstPath, String firstBody, String secondPath, String secondBody) {
        CompletableFuture<Reply> first = asyncPost(firstPath, firstBody);
        CompletableFuture<Reply> second = asyncPost(secondPath, secondBody);
        return List.of(first.join(), second.join());
    }

    private CompletableFuture<Reply> asyncPost(String path, String body) {
        return http.sendAsync(build("POST", path, body, null, key()), HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> new Reply(response.statusCode(), response.body()));
    }

    private Reply get(String path, String token) throws IOException, InterruptedException {
        return request("GET", path, null, token, null);
    }

    private Reply post(String path, String body) throws IOException, InterruptedException {
        return request("POST", path, body, null, key());
    }

    private Reply request(String method, String path, String body, String token, String requestId)
            throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(build(method, path, body, token, requestId),
                HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body());
    }

    private HttpRequest build(String method, String path, String body, String token, String requestId) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (requestId != null) {
            request.header("Idempotency-Key", requestId);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    private record Reply(int status, String raw) {
        JsonNode expect(int statusCode) {
            assertThat(status).as(raw).isEqualTo(statusCode);
            return JsonMapper.builder().build().readTree(raw);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock(new AtomicReference<>(BEFORE_MIDNIGHT), ZoneId.of("Asia/Shanghai"));
        }
    }

    static final class TestClock extends Clock {
        private final AtomicReference<Instant> time;
        private final ZoneId zone;

        TestClock(AtomicReference<Instant> time, ZoneId zone) {
            this.time = time;
            this.zone = zone;
        }

        void set(Instant now) {
            time.set(now);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId nextZone) {
            return new TestClock(time, nextZone);
        }

        @Override
        public Instant instant() {
            return time.get();
        }
    }
}
