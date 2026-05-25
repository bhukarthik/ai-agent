package com.aiagent.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.*;

@Slf4j
@Component
@RequiredArgsConstructor
public class GitHubClient {

    @Value("${github.token}")
    private String token;

    @Value("${github.api-base}")
    private String apiBase;

    @Value("${github.frontend.repo-owner}")
    private String feOwner;

    @Value("${github.frontend.repo-name}")
    private String feRepo;

    @Value("${github.backend.repo-owner}")
    private String beOwner;

    @Value("${github.backend.repo-name}")
    private String beRepo;

    @Value("${app.analysis.max-code-lines:300}")
    private int maxCodeLines;

    private final ObjectMapper objectMapper;

    /**
     * Fetch file content from the frontend React repo.
     *
     * @param filePath e.g. "src/screens/HomeScreen.js"
     * @param branch   git branch name (default: main)
     */
    public String fetchFrontendFile(String filePath, String branch) {
        return fetchFileContent(feOwner, feRepo, filePath, branch);
    }

    /**
     * Fetch file content from the backend Spring Boot repo.
     *
     * @param filePath e.g. "src/main/java/com/app/service/OrderService.java"
     * @param branch   git branch name (default: main)
     */
    public String fetchBackendFile(String filePath, String branch) {
        return fetchFileContent(beOwner, beRepo, filePath, branch);
    }

    /**
     * Search for files matching keywords in both repos (uses GitHub search API).
     * Returns a map of filePath -> truncated content.
     */
    public Map<String, String> searchRelevantFiles(String keywords, String branch) {
        Map<String, String> results = new LinkedHashMap<>();
        String query = keywords + " repo:" + feOwner + "/" + feRepo;
        searchAndFetch(query, feOwner, feRepo, branch, results);
        query = keywords + " repo:" + beOwner + "/" + beRepo;
        searchAndFetch(query, beOwner, beRepo, branch, results);
        return results;
    }

    // ── private helpers ──────────────────────────────────────────────────────

    private void searchAndFetch(String query, String owner, String repo,
                                String branch, Map<String, String> results) {
        try {
            String json = buildClient()
                    .get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/search/code")
                            .queryParam("q", query)
                            .queryParam("per_page", "5")
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            JsonNode root = objectMapper.readTree(json);
            JsonNode items = root.path("items");
            if (items.isArray()) {
                for (JsonNode item : items) {
                    String path = item.path("path").asText();
                    String content = fetchFileContent(owner, repo, path, branch);
                    if (content != null) {
                        results.put(owner + "/" + repo + "/" + path, content);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("GitHub search failed for query [{}]: {}", query, e.getMessage());
        }
    }

    private String fetchFileContent(String owner, String repo, String filePath, String branch) {
        if (branch == null || branch.isBlank()) branch = "main";
        log.debug("Fetching GitHub file: {}/{}/{} @ {}", owner, repo, filePath, branch);
        try {
            String json = buildClient()
                    .get()
                    .uri("/repos/{owner}/{repo}/contents/{path}?ref={branch}",
                            owner, repo, filePath, branch)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            JsonNode node = objectMapper.readTree(json);
            String encoded = node.path("content").asText("").replace("\n", "");
            if (encoded.isBlank()) return null;

            String decoded = new String(Base64.getDecoder().decode(encoded));
            return truncateToLines(decoded, maxCodeLines);
        } catch (Exception e) {
            log.warn("Could not fetch file {}/{}/{}: {}", owner, repo, filePath, e.getMessage());
            return null;
        }
    }

    private String truncateToLines(String content, int maxLines) {
        String[] lines = content.split("\n");
        if (lines.length <= maxLines) return content;
        return String.join("\n", Arrays.copyOf(lines, maxLines))
                + "\n\n... [truncated after " + maxLines + " lines] ...";
    }

    private WebClient buildClient() {
        return WebClient.builder()
                .baseUrl(apiBase)
                .defaultHeader("Authorization", "Bearer " + token)
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }
}
