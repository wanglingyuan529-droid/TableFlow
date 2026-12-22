package com.tableflow.ai;

import com.tableflow.service.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class DeepSeekClient {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final ObjectReader reader;
    private final URI endpoint;
    private final Duration timeout;
    private final String apiKey;
    private final String model;

    @Autowired
    public DeepSeekClient(ObjectMapper mapper,
                          @Value("${DEEPSEEK_API_KEY:}") String apiKey,
                          @Value("${DEEPSEEK_MODEL:deepseek-flash}") String model) {
        this(mapper, apiKey, model, URI.create("https://api.deepseek.com/chat/completions"),
                Duration.ofSeconds(10));
    }

    DeepSeekClient(ObjectMapper mapper, String apiKey, String model, URI endpoint, Duration timeout) {
        this.http = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.mapper = mapper;
        this.reader = mapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
        this.endpoint = endpoint;
        this.timeout = timeout;
        this.apiKey = apiKey.strip();
        this.model = model.strip();
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty() && !model.isEmpty() && apiKey.chars().allMatch(character -> character > 32 && character < 127);
    }

    public JsonNode complete(String systemPrompt, Object input) {
        if (!isConfigured()) {
            throw new BusinessException(503, "AI_NOT_CONFIGURED", "尚未配置 DeepSeek。");
        }

        String body = mapper.writeValueAsString(Map.of(
                "model", model,
                "stream", false,
                "max_tokens", 1000,
                "thinking", Map.of("type", "disabled"),
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", mapper.writeValueAsString(input)))));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() != 200) {
            throw upstreamFailure(response.statusCode());
        }
        try {
            JsonNode choice = reader.readTree(response.body()).path("choices").path(0);
            JsonNode message = choice.path("message").path("content");
            if (!"stop".equals(choice.path("finish_reason").stringValue("")) || !message.isString()
                    || message.stringValue().isBlank()) {
                throw invalidReply();
            }
            JsonNode result = reader.readTree(message.stringValue());
            if (!result.isObject()) {
                throw invalidReply();
            }
            return result;
        } catch (JacksonException malformed) {
            throw invalidReply();
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeoutReached) {
            response.cancel(true);
            throw timeoutFailure();
        } catch (InterruptedException interrupted) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            throw new BusinessException(503, "AI_UNAVAILABLE", "DeepSeek 调用已中断。");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof HttpTimeoutException) {
                throw timeoutFailure();
            }
            if (failed.getCause() instanceof IOException) {
                throw new BusinessException(503, "AI_UNAVAILABLE", "暂时无法连接 DeepSeek。");
            }
            throw new BusinessException(502, "AI_UNAVAILABLE", "DeepSeek 暂时无法返回结果。");
        }
    }

    private BusinessException upstreamFailure(int status) {
        return switch (status) {
            case 401, 403 -> new BusinessException(503, "AI_AUTHENTICATION_FAILED", "DeepSeek 配置无法通过验证。");
            case 402 -> new BusinessException(503, "AI_INSUFFICIENT_BALANCE", "DeepSeek 账户余额不足。");
            case 429 -> new BusinessException(503, "AI_RATE_LIMITED", "DeepSeek 当前调用较多，请稍后重试。");
            default -> new BusinessException(502, "AI_UNAVAILABLE", "DeepSeek 暂时无法返回结果。");
        };
    }

    private BusinessException timeoutFailure() {
        return new BusinessException(504, "AI_TIMEOUT", "DeepSeek 响应超时。");
    }

    private BusinessException invalidReply() {
        return new BusinessException(502, "AI_INVALID_RESPONSE", "DeepSeek 返回的内容无法读取。");
    }
}
