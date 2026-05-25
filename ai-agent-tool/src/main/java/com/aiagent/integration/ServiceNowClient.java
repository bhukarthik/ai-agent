package com.aiagent.integration;

import com.aiagent.dto.IncidentDto;
import com.aiagent.dto.SnowCommentDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class ServiceNowClient {

    @Value("${servicenow.base-url}")
    private String baseUrl;

    @Value("${servicenow.username}")
    private String username;

    @Value("${servicenow.password}")
    private String password;

    @Value("${servicenow.api-key:}")
    private String apiKey;

    @Value("${servicenow.incident-table}")
    private String incidentTable;

    private final ObjectMapper objectMapper;

    private WebClient buildClient() {
        return WebClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.AUTHORIZATION, basicAuth())
                .build();
    }

    private String basicAuth() {
        String creds = username + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(creds.getBytes());
    }

    /**
     * Fetch an incident by its number (e.g. INC0012345).
     */
    public IncidentDto fetchIncident(String incidentNumber) {
        log.info("Fetching ServiceNow incident: {}", incidentNumber);

        String json = buildClient()
                .get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/now/table/{table}")
                        .queryParam("sysparm_query", "number=" + incidentNumber)
                        .queryParam("sysparm_limit", "1")
                        .queryParam("sysparm_fields",
                                "sys_id,number,short_description,description," +
                                "u_steps_to_reproduce,u_expected_behavior,u_actual_behavior," +
                                "priority,state,assigned_to,category,opened_at,comments")
                        .build(incidentTable))
                .retrieve()
                .bodyToMono(String.class)
                .block();

        return parseIncidentJson(json);
    }

    /**
     * Post a work note back to the incident (e.g. missing info prompts, final report link).
     */
    public void postWorkNote(String sysId, String workNote) {
        log.info("Posting work note to incident sysId: {}", sysId);

        String body = "{\"work_notes\": \"" + escapeJson(workNote) + "\"}";

        buildClient()
                .patch()
                .uri("/api/now/table/{table}/{sysId}", incidentTable, sysId)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .block();
    }

    // ── private helpers ──────────────────────────────────────────────────────

    private IncidentDto parseIncidentJson(String json) {
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode result = root.path("result");
            if (result.isArray() && result.size() > 0) {
                JsonNode inc = result.get(0);
                return IncidentDto.builder()
                        .sysId(textOf(inc, "sys_id"))
                        .number(textOf(inc, "number"))
                        .shortDescription(textOf(inc, "short_description"))
                        .description(textOf(inc, "description"))
                        .stepsToReproduce(textOf(inc, "u_steps_to_reproduce"))
                        .expectedBehavior(textOf(inc, "u_expected_behavior"))
                        .actualBehavior(textOf(inc, "u_actual_behavior"))
                        .priority(textOf(inc, "priority"))
                        .state(textOf(inc, "state"))
                        .assignedTo(textOf(inc, "assigned_to"))
                        .category(textOf(inc, "category"))
                        .openedAt(parseDate(textOf(inc, "opened_at")))
                        .comments(List.of())
                        .build();
            }
        } catch (Exception e) {
            log.error("Failed to parse ServiceNow response", e);
        }
        return null;
    }

    private String textOf(JsonNode node, String field) {
        JsonNode f = node.path(field);
        if (f.isObject()) return f.path("display_value").asText("");
        return f.asText("");
    }

    private LocalDateTime parseDate(String dateStr) {
        if (dateStr == null || dateStr.isBlank()) return null;
        try {
            return LocalDateTime.parse(dateStr,
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception e) {
            return null;
        }
    }

    private String escapeJson(String input) {
        return input == null ? "" : input.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }
}
