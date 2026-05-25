package com.aiagent.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class OllamaClient {

    @Value("${ollama.base-url}")
    private String baseUrl;

    @Value("${ollama.model}")
    private String model;

    @Value("${ollama.temperature:0.2}")
    private double temperature;

    @Value("${ollama.context-window:8192}")
    private int contextWindow;

    @Value("${ollama.timeout-seconds:120}")
    private long timeoutSeconds;

    private final ObjectMapper objectMapper;

    /**
     * Send a prompt to Ollama and return the full text response (non-streaming).
     */
    public String generate(String systemPrompt, String userPrompt) {
        log.info("Sending prompt to Ollama model: {}", model);

        Map<String, Object> body = Map.of(
                "model", model,
                "stream", false,
                "options", Map.of(
                        "temperature", temperature,
                        "num_ctx", contextWindow
                ),
                "system", systemPrompt,
                "prompt", userPrompt
        );

        try {
            String responseJson = WebClient.builder()
                    .baseUrl(baseUrl)
                    .build()
                    .post()
                    .uri("/api/generate")
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .block();

            JsonNode node = objectMapper.readTree(responseJson);
            return node.path("response").asText("");
        } catch (Exception e) {
            log.error("Ollama generation failed", e);
            throw new RuntimeException("LLM generation failed: " + e.getMessage(), e);
        }
    }

    /**
     * Check if Ollama is reachable and the configured model is available.
     */
    public boolean isHealthy() {
        try {
            String response = WebClient.builder()
                    .baseUrl(baseUrl)
                    .build()
                    .get()
                    .uri("/api/tags")
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofSeconds(5))
                    .block();
            return response != null && response.contains(model);
        } catch (Exception e) {
            log.warn("Ollama health check failed: {}", e.getMessage());
            return false;
        }
    }
}
