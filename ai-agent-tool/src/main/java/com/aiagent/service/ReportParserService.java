package com.aiagent.service;

import com.aiagent.dto.AnalysisReportDto;
import com.aiagent.dto.IncidentDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the free-text LLM output into a structured AnalysisReportDto
 * by extracting known section headers.
 */
@Slf4j
@Service
public class ReportParserService {

    private static final List<String> SECTIONS = List.of(
            "SUMMARY", "EXPECTED BEHAVIOR", "ACTUAL BEHAVIOR",
            "ROOT CAUSE ANALYSIS", "RECOMMENDATION", "WORKAROUND",
            "MISSING INFORMATION"
    );

    public AnalysisReportDto parse(
            String llmResponse,
            IncidentDto incident,
            List<String> knownMissingFields,
            boolean missingInfoPosted,
            Set<String> codeFiles,
            String logContext,
            String dbResult,
            String modelName
    ) {
        Map<String, String> sections = extractSections(llmResponse);

        List<String> missingInfo = new ArrayList<>(knownMissingFields);
        String llmMissing = sections.getOrDefault("MISSING INFORMATION", "");
        if (!llmMissing.isBlank() && !llmMissing.equalsIgnoreCase("none")
                && !llmMissing.equalsIgnoreCase("n/a")) {
            // Add any AI-identified missing info that isn't already listed
            Arrays.stream(llmMissing.split("\n"))
                    .map(String::trim)
                    .filter(s -> !s.isBlank() && !s.startsWith("#"))
                    .map(s -> s.replaceFirst("^[-•*]\\s*", ""))
                    .filter(s -> !s.isBlank())
                    .forEach(item -> {
                        if (missingInfo.stream().noneMatch(m -> m.equalsIgnoreCase(item))) {
                            missingInfo.add(item);
                        }
                    });
        }

        return AnalysisReportDto.builder()
                .incidentNumber(incident.getNumber())
                .incidentSummary(sections.getOrDefault("SUMMARY", incident.getShortDescription()))
                .expectedBehavior(sections.getOrDefault("EXPECTED BEHAVIOR",
                        incident.getExpectedBehavior()))
                .actualBehavior(sections.getOrDefault("ACTUAL BEHAVIOR",
                        incident.getActualBehavior()))
                .rootCauseSummary(sections.getOrDefault("ROOT CAUSE ANALYSIS", ""))
                .recommendation(sections.getOrDefault("RECOMMENDATION", ""))
                .workaround(sections.getOrDefault("WORKAROUND", ""))
                .missingInformation(missingInfo)
                .missingInfoPostedToSnow(missingInfoPosted)
                .relevantCodeFiles(new ArrayList<>(codeFiles))
                .relevantLogExcerpts(extractLogHighlights(logContext))
                .dbQueryResult(dbResult)
                .generatedAt(LocalDateTime.now())
                .llmModel(modelName)
                .build();
    }

    // ── private helpers ──────────────────────────────────────────────────────

    private Map<String, String> extractSections(String text) {
        Map<String, String> result = new LinkedHashMap<>();
        if (text == null || text.isBlank()) return result;

        // Build regex that matches any section header
        String headerPattern = SECTIONS.stream()
                .map(s -> "##\\s+" + Pattern.quote(s))
                .reduce((a, b) -> a + "|" + b)
                .orElse("");

        Pattern splitter = Pattern.compile("(?=" + headerPattern + ")",
                Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        String[] chunks = splitter.split(text);

        for (String chunk : chunks) {
            if (chunk.isBlank()) continue;
            for (String section : SECTIONS) {
                if (chunk.toUpperCase().startsWith("## " + section)) {
                    String body = chunk.replaceFirst("(?i)##\\s+" + Pattern.quote(section), "")
                                       .trim();
                    result.put(section, body);
                    break;
                }
            }
        }
        return result;
    }

    private List<String> extractLogHighlights(String logContext) {
        if (logContext == null || logContext.isBlank()) return List.of();
        return Arrays.stream(logContext.split("\n"))
                .filter(l -> l.toUpperCase().contains("ERROR")
                        || l.toUpperCase().contains("EXCEPTION")
                        || l.toUpperCase().contains("CAUSED BY"))
                .limit(10)
                .toList();
    }
}
