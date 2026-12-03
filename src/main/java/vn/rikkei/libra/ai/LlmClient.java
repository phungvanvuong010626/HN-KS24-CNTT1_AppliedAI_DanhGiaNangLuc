package vn.rikkei.libra.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.libra.common.BusinessException;

/** Client gọi API Chat Completions kiểu OpenAI qua java.net.http. */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final long MAX_RETRY_AFTER_MS = 3_000L;
    private static final long DEFAULT_RETRY_AFTER_MS = 1_000L;

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public LlmClient(
            @Value("${llm.base-url}") String baseUrl,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model}") String model,
            @Value("${llm.timeout-seconds:20}") int timeoutSeconds,
            ObjectMapper objectMapper) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(this.timeoutSeconds))
                .build();
    }

    public String getModel() {
        return model;
    }

    public String chat(String systemPrompt, String userPrompt) {
        Map<String, Object> payload = Map.of(
                "model", model,
                "temperature", 0.2,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)));

        String requestJson;
        try {
            requestJson = objectMapper.writeValueAsString(payload);
        } catch (IOException ex) {
            throw unavailable("Không thể tạo yêu cầu gửi tới dịch vụ AI");
        }

        HttpRequest request = buildRequest(requestJson);
        HttpResponse<String> response = sendWithRateLimitRetry(request);

        if (response.statusCode() != 200) {
            log.warn("Dịch vụ AI trả mã HTTP {}", response.statusCode());
            throw unavailable("Dịch vụ AI tạm thời không phản hồi");
        }

        return extractMessageContent(response.body());
    }

    private HttpRequest buildRequest(String requestJson) {
        try {
            return HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException ex) {
            throw unavailable("Cấu hình địa chỉ dịch vụ AI không hợp lệ");
        }
    }

    private HttpResponse<String> sendWithRateLimitRetry(HttpRequest request) {
        HttpResponse<String> response = sendOnce(request);
        if (response.statusCode() == 429) {
            long delayMs = resolveRetryAfterMs(response);
            sleepQuietly(delayMs);
            response = sendOnce(request);
        }
        return response;
    }

    private HttpResponse<String> sendOnce(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable("Dịch vụ AI bị gián đoạn");
        } catch (IOException ex) {
            log.warn("Lỗi kết nối hoặc quá thời gian khi gọi dịch vụ AI: {}", ex.getClass().getSimpleName());
            throw unavailable("Dịch vụ AI tạm thời không phản hồi");
        }
    }

    private long resolveRetryAfterMs(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .map(String::trim)
                .map(val -> {
                    try {
                        long seconds = Long.parseLong(val);
                        if (seconds <= 0) {
                            return DEFAULT_RETRY_AFTER_MS;
                        }
                        return Math.min(seconds * 1_000L, MAX_RETRY_AFTER_MS);
                    } catch (NumberFormatException ex) {
                        return DEFAULT_RETRY_AFTER_MS;
                    }
                })
                .orElse(DEFAULT_RETRY_AFTER_MS);
    }

    private void sleepQuietly(long delayMs) {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable("Dịch vụ AI bị gián đoạn");
        }
    }

    private String extractMessageContent(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            throw new InvalidAiOutputException("Phản hồi từ dịch vụ AI rỗng");
        }
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new InvalidAiOutputException("Thiếu danh sách choices từ dịch vụ AI");
            }
            JsonNode contentNode = choices.get(0).path("message").path("content");
            if (!contentNode.isTextual() || contentNode.asText().isBlank()) {
                throw new InvalidAiOutputException("Nội dung message.content từ dịch vụ AI không hợp lệ");
            }
            return contentNode.asText();
        } catch (IOException ex) {
            throw new InvalidAiOutputException("Không đọc được JSON phản hồi từ dịch vụ AI");
        }
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static BusinessException unavailable(String message) {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE", message);
    }
}
