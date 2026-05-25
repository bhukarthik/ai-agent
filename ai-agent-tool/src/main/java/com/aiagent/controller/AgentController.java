package com.aiagent.controller;

import com.aiagent.dto.AnalysisReportDto;
import com.aiagent.dto.AnalysisRequestDto;
import com.aiagent.integration.OllamaClient;
import com.aiagent.service.AnalysisOrchestratorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Controller
@RequiredArgsConstructor
public class AgentController {

    private final AnalysisOrchestratorService orchestratorService;
    private final OllamaClient ollamaClient;

    // Simple in-memory job store (swap for Redis in production)
    private final ConcurrentHashMap<String, Object> jobResults = new ConcurrentHashMap<>();

    // ── UI Pages ─────────────────────────────────────────────────────────────

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("ollamaHealthy", ollamaClient.isHealthy());
        return "index";
    }

    @GetMapping("/report/{incidentNumber}")
    public String reportPage(@PathVariable String incidentNumber, Model model) {
        Object result = jobResults.get(incidentNumber);
        if (result instanceof AnalysisReportDto report) {
            model.addAttribute("report", report);
            return "report";
        } else if (result instanceof String status) {
            model.addAttribute("status", status);
            model.addAttribute("incidentNumber", incidentNumber);
            return "loading";
        }
        model.addAttribute("incidentNumber", incidentNumber);
        model.addAttribute("status", "NOT_FOUND");
        return "loading";
    }

    // ── REST API ──────────────────────────────────────────────────────────────

    /**
     * Kick off async analysis.
     * Accepts multipart form: incidentNumber, optional files, optional SQL result.
     */
    @PostMapping(value = "/api/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseBody
    public ResponseEntity<Map<String, String>> startAnalysis(
            @RequestParam("incidentNumber") String incidentNumber,
            @RequestParam(value = "githubBranch", required = false) String branch,
            @RequestParam(value = "codeFilePaths", required = false) String codeFilePaths,
            @RequestParam(value = "dbQuery", required = false) String dbQuery,
            @RequestParam(value = "dbQueryResult", required = false) String dbQueryResult,
            @RequestParam(value = "logFiles", required = false) List<MultipartFile> logFiles,
            @RequestParam(value = "wireframe", required = false) MultipartFile wireframe
    ) {
        if (incidentNumber == null || incidentNumber.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "incidentNumber is required"));
        }

        AnalysisRequestDto request = AnalysisRequestDto.builder()
                .incidentNumber(incidentNumber.trim())
                .githubBranch(branch)
                .codeFilePaths(codeFilePaths)
                .dbQuery(dbQuery)
                .build();

        jobResults.put(incidentNumber, "IN_PROGRESS");

        // Run asynchronously
        CompletableFuture<AnalysisReportDto> future =
                orchestratorService.analyze(request, logFiles, wireframe, dbQueryResult);

        future.thenAccept(report -> {
            jobResults.put(incidentNumber, report);
            log.info("Analysis job complete for {}", incidentNumber);
        }).exceptionally(ex -> {
            jobResults.put(incidentNumber, "FAILED: " + ex.getMessage());
            log.error("Analysis job failed for {}: {}", incidentNumber, ex.getMessage());
            return null;
        });

        return ResponseEntity.accepted()
                .body(Map.of(
                        "status", "ACCEPTED",
                        "incidentNumber", incidentNumber,
                        "pollUrl", "/api/status/" + incidentNumber,
                        "reportUrl", "/report/" + incidentNumber
                ));
    }

    /**
     * Poll for job status.
     */
    @GetMapping("/api/status/{incidentNumber}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getStatus(
            @PathVariable String incidentNumber) {

        Object result = jobResults.get(incidentNumber);

        if (result == null) {
            return ResponseEntity.ok(Map.of("status", "NOT_FOUND"));
        } else if (result instanceof AnalysisReportDto) {
            return ResponseEntity.ok(Map.of(
                    "status", "COMPLETE",
                    "reportUrl", "/report/" + incidentNumber
            ));
        } else if (result instanceof String s && s.startsWith("FAILED")) {
            return ResponseEntity.ok(Map.of("status", "FAILED", "error", s));
        } else {
            return ResponseEntity.ok(Map.of("status", "IN_PROGRESS"));
        }
    }

    /**
     * Return report as JSON for API consumers.
     */
    @GetMapping("/api/report/{incidentNumber}")
    @ResponseBody
    public ResponseEntity<?> getReport(@PathVariable String incidentNumber) {
        Object result = jobResults.get(incidentNumber);
        if (result instanceof AnalysisReportDto report) {
            return ResponseEntity.ok(report);
        }
        return ResponseEntity.notFound().build();
    }

    /**
     * Ollama health check endpoint.
     */
    @GetMapping("/api/health")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> health() {
        boolean ollama = ollamaClient.isHealthy();
        return ResponseEntity.ok(Map.of(
                "status", ollama ? "UP" : "DEGRADED",
                "ollama", ollama
        ));
    }
}
