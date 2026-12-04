package com.sky.agent.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * MiMo-v2.5 API 客户端（Anthropic 协议）
 * 直接 HTTP 调用，绕过 langchain4j 的 thinking 枚举不支持问题
 * 补超时 + 失败重试 + 抛类型化异常，不再静默返回 "{}"
 */
@Slf4j
@Component
public class MiMoClient {

    private final String baseUrl;
    private final String apiKey;
    private final String modelName;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public MiMoClient(@Value("${sky.mimo.api.base-url}") String baseUrl,
                      @Value("${sky.mimo.api.api-key}") String apiKey,
                      @Value("${sky.mimo.api.model-name}") String modelName) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.modelName = modelName;
        this.objectMapper = new ObjectMapper();
        // 【改动 1】超时：原来 new RestTemplate() 无超时，AI 卡住会永久占着线程池
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);     // 连不上 3 秒放弃
        factory.setReadTimeout(30_000);      // AI 生成慢，读给 30 秒
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 发送聊天请求，返回文本回复（不控制 thinking）
     */
    public String chat(String systemPrompt, String userPrompt) {
        return chat(systemPrompt, userPrompt, false);
    }

    /**
     * 发送聊天请求，返回文本回复
     * @param disableThinking 禁用思考模式（结构化提取任务建议禁用以提速）
     */
    public String chat(String systemPrompt, String userPrompt, boolean disableThinking) {
        // 【改动 2】包一层重试，上层 MealPlanGraph 完全无感
        return withRetry(() -> doChat(systemPrompt, userPrompt, disableThinking));
    }
    /** 单次真实调用 */
    private String doChat(String systemPrompt, String userPrompt, boolean disableThinking) {
        try {
            Map<String, Object> body = buildRequestBody(systemPrompt, userPrompt, disableThinking);
            String jsonBody = objectMapper.writeValueAsString(body);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-api-key", apiKey);                 // Anthropic 协议规定
            headers.set("anthropic-version", "2023-06-01");   // Anthropic 协议规定

            HttpEntity<String> request = new HttpEntity<>(jsonBody, headers);

            ResponseEntity<String> response = restTemplate.postForEntity(
                    baseUrl + "/messages", request, String.class);

            // 【改动 3】删掉原来那个 is2xxSuccessful 判断——那是死代码：
            // RestTemplate 遇到 4xx/5xx 会直接抛异常，根本走不到这里
            return extractText(response.getBody());

        } catch (ResourceAccessException e) {
            // 连接不上 / 读超时
            throw new AiClientException(AiClientException.Type.TIMEOUT, "AI 连接/读取超时", e);
        } catch (HttpServerErrorException e) {
            // 服务端 5xx
            throw new AiClientException(AiClientException.Type.SERVER_ERROR,
                    "AI 服务错误 " + e.getRawStatusCode(), e);
        } catch (HttpClientErrorException e) {
            // 客户端 4xx（key 错、限流等）
            throw new AiClientException(AiClientException.Type.CLIENT_ERROR,
                    "AI 请求被拒 " + e.getRawStatusCode(), e);
        } catch (AiClientException e) {
            throw e;  // extractText 抛的，原样透传
        } catch (Exception e) {
            // 兜底：JSON 序列化失败等
            throw new AiClientException(AiClientException.Type.BAD_RESPONSE,
                    "AI 调用异常: " + e.getMessage(), e);
        }
    }

    /** 重试包装：超时/5xx/格式错重试 3 次，认证错直接失败 */
    private String withRetry(Supplier<String> call) {
        AiClientException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                return call.get();
            } catch (AiClientException e) {
                if (!e.isRetryable()) {
                    throw e;   // 401/403 重试也没用，直接失败
                }
                last = e;
                log.warn("AI 调用失败，第 {} 次重试: {}", i + 1, e.getMessage());
                try {
                    Thread.sleep(500L * (i + 1));   // 500ms、1000ms 递增退避
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;   // 三次都失败，抛最后一次异常
    }

    private Map<String, Object> buildRequestBody(String systemPrompt, String userPrompt, boolean disableThinking) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelName);
        body.put("max_tokens", 4096);

        if (disableThinking) {
            Map<String, Object> thinking = new LinkedHashMap<>();
            thinking.put("type", "disabled");
            body.put("thinking", thinking);
        }

        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            body.put("system", systemPrompt);
        }

        List<Map<String, Object>> messages = new ArrayList<>();
        Map<String, Object> userMsg = new LinkedHashMap<>();
        userMsg.put("role", "user");
        userMsg.put("content", userPrompt);
        messages.add(userMsg);
        body.put("messages", messages);

        return body;
    }

    /** 从响应中提取 text 块（跳过 thinking 块）——失败改为抛异常 */
    private String extractText(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode content = root.get("content");
            if (content != null && content.isArray()) {
                for (JsonNode block : content) {
                    JsonNode typeNode = block.get("type");   // 先判空，原来这里可能 NPE
                    if (typeNode != null && "text".equals(typeNode.asText())) {
                        JsonNode textNode = block.get("text");
                        if (textNode != null) {
                            return textNode.asText().trim();
                        }
                    }
                }
            }
            throw new AiClientException(AiClientException.Type.BAD_RESPONSE,
                    "AI 响应中未找到 text 内容: " + responseBody);
        } catch (AiClientException e) {
            throw e;
        } catch (Exception e) {
            throw new AiClientException(AiClientException.Type.BAD_RESPONSE,
                    "解析 AI 响应失败: " + responseBody, e);
        }
    }
}
