package com.aiagent.dto;

import lombok.Builder;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

// ─── Incident from ServiceNow ─────────────────────────────────────────────────

@Data
@Builder
public class IncidentDto {
    private String sysId;
    private String number;
    private String shortDescription;
    private String description;
    private String stepsToReproduce;
    private String expectedBehavior;
    private String actualBehavior;
    private String priority;
    private String state;
    private String assignedTo;
    private String category;
    private LocalDateTime openedAt;
    private List<String> comments;
}

// ─── Analysis Request (submitted from UI) ─────────────────────────────────────

@Data
@Builder
public class AnalysisRequestDto {
    private String incidentNumber;

    // Optional: GitHub branch or commit SHA to diff against
    private String githubBranch;

    // Optional: raw SQL query to run against the target DB
    private String dbQuery;

    // Optional: comma-separated paths inside the repo to focus on
    private String codeFilePaths;

    // Multipart file uploads are handled separately via MultipartFile in controller
}

// ─── Analysis Report returned to UI ──────────────────────────────────────────

@Data
@Builder
public class AnalysisReportDto {
    private String incidentNumber;
    private String incidentSummary;

    private String expectedBehavior;
    private String actualBehavior;

    private String rootCauseSummary;
    private String recommendation;
    private String workaround;

    private List<String> missingInformation;
    private boolean missingInfoPostedToSnow;

    private List<String> relevantCodeFiles;
    private List<String> relevantLogExcerpts;
    private String dbQueryResult;

    private LocalDateTime generatedAt;
    private String llmModel;
}

// ─── ServiceNow comment/update payload ────────────────────────────────────────

@Data
@Builder
public class SnowCommentDto {
    private String sysId;
    private String workNotes;
    private String comments;
}
