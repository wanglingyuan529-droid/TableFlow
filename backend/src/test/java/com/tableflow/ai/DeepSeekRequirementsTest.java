package com.tableflow.ai;

import com.sun.net.httpserver.HttpServer;
import com.tableflow.ai.RequirementsInterpreter.Context;
import com.tableflow.ai.RequirementsInterpreter.Draft;
import com.tableflow.ai.RequirementsInterpreter.Input;
import com.tableflow.domain.Restaurant.Feature;
import com.tableflow.service.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeepSeekRequirementsTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicReference<String> reply = new AtomicReference<>();
    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger delay = new AtomicInteger();
    private HttpServer server;
    private URI endpoint;

    @BeforeEach
    void startProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            calls.incrementAndGet();
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            sent.set(json.readTree(exchange.getRequestBody()));
            if (delay.get() > 0) {
                try {
                    Thread.sleep(delay.get());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] response = reply.get().getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(status.get(), response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions");
    }

    @AfterEach
    void stopProvider() {
        server.stop(0);
    }

    @Test
    void sendsOnlyContextForRecognitionAndPreservesUnmentionedNeedsAcrossTurns() {
        answer("""
                {"partySize":5,"required":["STROLLER_SPACE"],"preferred":["WINDOW"],"questions":[],"warnings":[]}
                """);
        RequirementsInterpreter interpreter = interpreter("stub-token", Duration.ofSeconds(2));
        Draft first = interpreter.interpret(new Input("我们五位，推着婴儿车，最好靠窗",
                new Context(5, Set.of(), Set.of()), List.of()));

        assertThat(first.required()).isEmpty();
        assertThat(first.note()).contains("婴儿车");
        assertThat(first.preferred()).containsExactly(Feature.WINDOW);
        assertThat(auth.get()).isEqualTo("Bearer stub-token");
        JsonNode request = sent.get();
        assertThat(request.path("model").stringValue()).isEqualTo("deepseek-flash");
        assertThat(request.path("thinking").path("type").stringValue()).isEqualTo("disabled");
        assertThat(request.path("response_format").path("type").stringValue()).isEqualTo("json_object");
        String outbound = request.path("messages").path(1).path("content").stringValue();
        assertThat(outbound).contains("推着婴儿车").doesNotContain("ticketId", "accessToken", "stub-token");

        answer("""
                {"partySize":5,"required":["STROLLER_SPACE"],"preferred":["AWAY_FROM_ENTRANCE"],"questions":[],"warnings":[]}
                """);
        Draft revised = interpreter.interpret(new Input("靠窗无所谓了，离门口远点",
                new Context(first.partySize(), first.required(), first.preferred(), first.note()), first.questions()));
        assertThat(revised.partySize()).isEqualTo(5);
        assertThat(revised.required()).isEmpty();
        assertThat(revised.note()).contains("婴儿车");
        assertThat(revised.preferred()).containsExactly(Feature.AWAY_FROM_ENTRANCE);
        assertThat(sent.get().path("messages").path(1).path("content").stringValue()).contains("婴儿车", "WINDOW");
    }

    @Test
    void acceptsAClarifyingQuestionAndUsesItOnFollowUp() {
        answer("""
                {"partySize":null,"required":[],"preferred":[],"questions":["总共是五位还是六位？"],"warnings":[]}
                """);
        RequirementsInterpreter interpreter = interpreter("stub-token", Duration.ofSeconds(2));
        Draft first = interpreter.interpret(new Input("我们五位，带个孩子",
                new Context(5, Set.of(), Set.of()), List.of()));
        assertThat(first.partySize()).isNull();
        assertThat(first.questions()).containsExactly("总共是五位还是六位？");

        answer("""
                {"partySize":6,"required":[],"preferred":[],"questions":[],"warnings":[]}
                """);
        assertThat(interpreter.interpret(new Input("总共六位", new Context(null, Set.of(), Set.of()),
                first.questions())).partySize()).isEqualTo(6);
        assertThat(sent.get().path("messages").path(1).path("content").stringValue()).contains("总共是五位还是六位");
    }

    @Test
    void rejectsBlankFieldsInvalidTypesAndTrailingJson() {
        RequirementsInterpreter interpreter = interpreter("stub-token", Duration.ofSeconds(2));
        Input input = new Input("两位", new Context(2, Set.of(), Set.of()), List.of());

        answer("   ");
        assertCode(() -> interpreter.interpret(input), "AI_INVALID_RESPONSE");
        answer("""
                {"partySize":"2","required":[],"preferred":[],"questions":[],"warnings":[]}
                """);
        assertCode(() -> interpreter.interpret(input), "AI_INVALID_RESPONSE");
        answer("""
                {"partySize":2,"required":["UNKNOWN"],"preferred":[],"questions":[],"warnings":[]}
                """);
        assertCode(() -> interpreter.interpret(input), "AI_INVALID_RESPONSE");
        answer("""
                {"partySize":2,"required":[],"preferred":[],"questions":[],"warnings":[]} {"extra":true}
                """);
        assertCode(() -> interpreter.interpret(input), "AI_INVALID_RESPONSE");
        assertThat(calls).hasValue(4);
    }

    @Test
    void reportsConfigurationBalanceAndTimeoutWithoutRetryOrEchoingProviderContent() {
        Input input = new Input("两位", new Context(2, Set.of(), Set.of()), List.of());

        assertCode(() -> interpreter("", Duration.ofSeconds(2)).interpret(input), "AI_NOT_CONFIGURED");
        assertThat(calls).hasValue(0);

        status.set(402);
        reply.set("provider diagnostic and secret");
        assertThatThrownBy(() -> interpreter("stub-token", Duration.ofSeconds(2)).interpret(input))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.code()).isEqualTo("AI_INSUFFICIENT_BALANCE");
                    assertThat(error.getMessage()).doesNotContain("provider diagnostic", "secret", "stub-token");
                });
        assertThat(calls).hasValue(1);

        status.set(200);
        delay.set(1_500);
        assertCode(() -> interpreter("stub-token", Duration.ofMillis(400)).interpret(input), "AI_TIMEOUT");
        assertThat(calls).hasValue(2);
    }

    private RequirementsInterpreter interpreter(String token, Duration timeout) {
        return new RequirementsInterpreter(new DeepSeekClient(json, token, "deepseek-flash", endpoint, timeout));
    }

    private void answer(String content) {
        reply.set(json.writeValueAsString(Map.of("choices",
                List.of(Map.of("finish_reason", "stop", "message", Map.of("content", content))))));
    }

    private void assertCode(Runnable request, String code) {
        assertThatThrownBy(request::run).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
