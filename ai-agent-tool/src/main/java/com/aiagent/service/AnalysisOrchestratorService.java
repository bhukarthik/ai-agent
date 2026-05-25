package com.aiagent.service;

import com.aiagent.dto.AnalysisRequestDto;
import com.aiagent.dto.AnalysisReportDto;
import com.aiagent.dto.IncidentDto;
import com.aiagent.integration.GitHubClient;
import com.aiagent.integration.OllamaClient;
import com.aiagent.integration.ServiceNowClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisOrchestratorService {

    private final ServiceNowClient snowClient;
    private final GitHubClient githubClient;
    private final OllamaClient ollamaClient;
    private final ReportParserService reportParserService;

    @Value("${app.analysis.max-log-lines:500}")
    private int maxLogLines;

    @Value("${ollama.model}")
    private String ollamaModel;

    // ── Public entry point ────────────────────────────────────────────────────

    @Async
    public CompletableFuture<AnalysisReportDto> analyze(
            AnalysisRequestDto request,
            List<MultipartFile> logFiles,
            MultipartFile wireframeImage,
            String dbQueryResult
    ) {
        log.info("Starting analysis for incident: {}", request.getIncidentNumber());

        // 1. Fetch incident from ServiceNow
        IncidentDto incident = snowClient.fetchIncident(request.getIncidentNumber());
        if (incident == null) {
            throw new RuntimeException("Incident not found in ServiceNow: " + request.getIncidentNumber());
        }

        // 2. Validate ticket completeness; post missing info prompts immediately
        List<String> missingFields = validateIncident(incident);
        boolean postedMissing = false;
        if (!missingFields.isEmpty()) {
            String noteText = buildMissingInfoNote(missingFields);
            snowClient.postWorkNote(incident.getSysId(), noteText);
            postedMissing = true;
            log.info("Posted missing info request to ServiceNow for incident {}", incident.getNumber());
        }

        // 3. Collect code context from GitHub
        Map<String, String> codeContext = collectCodeContext(request, incident);

        // 4. Parse uploaded log files
        String logContext = parseLogFiles(logFiles);

        // 5. Encode wireframe image if provided (pass as description hint)
        String wireframeNote = wireframeImage != null && !wireframeImage.isEmpty()
                ? "[Wireframe uploaded: " + wireframeImage.getOriginalFilename() + " — described by user context]"
                : "";

        // 6. Build master prompt and call Ollama
        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(incident, codeContext, logContext,
                dbQueryResult, wireframeNote, missingFields);

        String llmResponse = ollamaClient.generate(systemPrompt, userPrompt);

        // 7. Parse structured sections from LLM response
        AnalysisReportDto report = reportParserService.parse(llmResponse, incident,
                missingFields, postedMissing, codeContext.keySet(),
                logContext, dbQueryResult, ollamaModel);

        // 8. Post final analysis summary back to ServiceNow
        String finalNote = buildFinalNote(report);
        snowClient.postWorkNote(incident.getSysId(), finalNote);

        log.info("Analysis complete for incident: {}", incident.getNumber());
        return CompletableFuture.completedFuture(report);
    }

    // ── Incident validation ───────────────────────────────────────────────────

    private List<String> validateIncident(IncidentDto inc) {
        List<String> missing = new ArrayList<>();
        if (isBlank(inc.getShortDescription())) missing.add("Short description");
        if (isBlank(inc.getDescription()))      missing.add("Detailed description");
        if (isBlank(inc.getStepsToReproduce())) missing.add("Steps to reproduce");
        if (isBlank(inc.getExpectedBehavior())) missing.add("Expected behavior");
        if (isBlank(inc.getActualBehavior()))   missing.add("Actual behavior");
        return missing;
    }

    private String buildMissingInfoNote(List<String> missingFields) {
        return "[AI Agent] The following information is missing from this incident ticket. " +
               "Please provide them to enable thorough analysis:\n\n" +
               missingFields.stream().map(f -> "• " + f).collect(Collectors.joining("\n")) +
               "\n\nAnalysis will proceed with available information, " +
               "but completeness will improve results.";
    }

    // ── Code context collection ───────────────────────────────────────────────

    private Map<String, String> collectCodeContext(AnalysisRequestDto request, IncidentDto incident) {
        Map<String, String> code = new LinkedHashMap<>();

        // If specific file paths were requested, fetch those directly
        if (!isBlank(request.getCodeFilePaths())) {
            String branch = isBlank(request.getGithubBranch()) ? "main" : request.getGithubBranch();
            for (String path : request.getCodeFilePaths().split(",")) {
                path = path.trim();
                if (path.isEmpty()) continue;
                String content = githubClient.fetchFrontendFile(path, branch);
                if (content == null) content = githubClient.fetchBackendFile(path, branch);
                if (content != null) code.put(path, content);
            }
        }

        // Also search by keywords extracted from incident description
        if (code.isEmpty()) {
            String keywords = extractKeywords(incident);
            if (!keywords.isBlank()) {
                String branch = isBlank(request.getGithubBranch()) ? "main" : request.getGithubBranch();
                code.putAll(githubClient.searchRelevantFiles(keywords, branch));
            }
        }

        return code;
    }

    private String extractKeywords(IncidentDto inc) {
        // Simple heuristic: first 5 meaningful words from short description
        String desc = isBlank(inc.getShortDescription())
                ? inc.getDescription() : inc.getShortDescription();
        if (desc == null) return "";
        return Arrays.stream(desc.split("\\s+"))
                .filter(w -> w.length() > 4)
                .limit(5)
                .collect(Collectors.joining(" "));
    }

    // ── Log parsing ───────────────────────────────────────────────────────────

    private String parseLogFiles(List<MultipartFile> logFiles) {
        if (logFiles == null || logFiles.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        for (MultipartFile file : logFiles) {
            if (file.isEmpty()) continue;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {

                sb.append("\n=== Log file: ").append(file.getOriginalFilename()).append(" ===\n");
                reader.lines()
                        .limit(maxLogLines)
                        .filter(line -> isSignificantLogLine(line))
                        .forEach(line -> sb.append(line).append("\n"));
            } catch (Exception e) {
                log.warn("Failed to read log file {}: {}", file.getOriginalFilename(), e.getMessage());
            }
        }
        return sb.toString();
    }

    private boolean isSignificantLogLine(String line) {
        if (line == null || line.isBlank()) return false;
        String upper = line.toUpperCase();
        return upper.contains("ERROR") || upper.contains("EXCEPTION")
                || upper.contains("WARN") || upper.contains("FATAL")
                || upper.contains("CAUSED BY") || upper.contains("STACK TRACE")
                || upper.contains("FAILED") || upper.contains("NULL");
    }

    // ── Prompt building ───────────────────────────────────────────────────────

    private String buildSystemPrompt() {
        return """
                You are an expert software incident analyst.
                Your job is to analyze bug incidents for a mobile application built with React Native (frontend)
                and Java Spring Boot microservices (backend).
                
                Always structure your response with these exact section headers:
                
                ## SUMMARY
                ## EXPECTED BEHAVIOR
                ## ACTUAL BEHAVIOR
                ## ROOT CAUSE ANALYSIS
                ## RECOMMENDATION
                ## WORKAROUND
                ## MISSING INFORMATION
                
                Be concise but thorough. If information is insufficient to determine root cause, say so clearly.
                Focus on actionable insights for developers.
                """;
    }

    private String buildUserPrompt(IncidentDto inc, Map<String, String> code,
                                   String logs, String dbResult,
                                   String wireframeNote, List<String> missingFields) {
        StringBuilder sb = new StringBuilder();

        sb.append("# Incident: ").append(inc.getNumber()).append("\n\n");
        sb.append("**Summary:** ").append(orNone(inc.getShortDescription())).append("\n");
        sb.append("**Description:** ").append(orNone(inc.getDescription())).append("\n");
        sb.append("**Steps to Reproduce:** ").append(orNone(inc.getStepsToReproduce())).append("\n");
        sb.append("**Expected Behavior:** ").append(orNone(inc.getExpectedBehavior())).append("\n");
        sb.append("**Actual Behavior:** ").append(orNone(inc.getActualBehavior())).append("\n");
        sb.append("**Priority:** ").append(orNone(inc.getPriority())).append("\n\n");

        if (!missingFields.isEmpty()) {
            sb.append("**NOTE — Missing info:** ")
              .append(String.join(", ", missingFields)).append("\n\n");
        }

        if (!code.isEmpty()) {
            sb.append("---\n# Relevant Code\n\n");
            code.forEach((path, content) -> {
                sb.append("### ").append(path).append("\n```\n").append(content).append("\n```\n\n");
            });
        }

        if (!logs.isBlank()) {
            sb.append("---\n# Log Excerpts\n").append(logs).append("\n\n");
        }

        if (dbResult != null && !dbResult.isBlank()) {
            sb.append("---\n# Database Query Result\n```\n").append(dbResult).append("\n```\n\n");
        }

        if (!wireframeNote.isBlank()) {
            sb.append("---\n# Wireframe Note\n").append(wireframeNote).append("\n\n");
        }

        sb.append("---\nPlease analyze the above incident and provide your structured report.");
        return sb.toString();
    }

    private String buildFinalNote(AnalysisReportDto report) {
        return "[AI Agent] Initial analysis complete.\n\n" +
               "Root cause: " + orNone(report.getRootCauseSummary()) + "\n\n" +
               "Recommendation: " + orNone(report.getRecommendation()) + "\n\n" +
               "See full report in the AI Agent tool.";
    }

    // ── Utilities ─────────────────────────────────────────────────────────────

    private boolean isBlank(String s) { return s == null || s.isBlank(); }
    private String orNone(String s)   { return (s == null || s.isBlank()) ? "[not provided]" : s; }
}
