# AI Incident Agent — Spring Boot

An AI-powered agent that fetches ServiceNow incident tickets, analyses code (GitHub), logs, database query results, and wireframes, then produces a structured root-cause report — all in a local-LLM environment using Ollama.

---

## Architecture

```
Browser UI (Thymeleaf)
    └── Spring Boot REST (AgentController)
            ├── ServiceNowClient        → GET/PATCH incidents via Table API
            ├── GitHubClient            → Fetch code files via GitHub REST API
            ├── OllamaClient            → Local LLM inference (llama3 / mistral)
            ├── AnalysisOrchestratorService   → Async job runner
            └── ReportParserService     → Structured extraction from LLM output
```

---

## Prerequisites

| Tool | Version |
|------|---------|
| Java | 17+ |
| Maven | 3.9+ |
| PostgreSQL | 14+ |
| [Ollama](https://ollama.ai) | latest |

---

## Quick Start

### 1. Install & pull a model in Ollama

```bash
# Install Ollama (macOS / Linux)
curl -fsSL https://ollama.ai/install.sh | sh

# Pull a model (choose one):
ollama pull llama3          # good general purpose
ollama pull mistral         # faster, lighter
ollama pull codellama       # better for code analysis

# Verify it's running
ollama list
```

### 2. Configure the application

Copy and edit `src/main/resources/application.properties`:

```properties
# ServiceNow — replace with your instance details
servicenow.base-url=https://YOUR_INSTANCE.service-now.com
servicenow.username=YOUR_USER
servicenow.password=YOUR_PASS

# GitHub — create a Personal Access Token with repo:read scope
github.token=ghp_YOUR_PAT
github.frontend.repo-owner=YOUR_ORG
github.frontend.repo-name=YOUR_REACT_REPO
github.backend.repo-owner=YOUR_ORG
github.backend.repo-name=YOUR_JAVA_REPO

# Ollama — change model name to match what you pulled
ollama.model=llama3
```

### 3. Set up PostgreSQL

```sql
CREATE USER aiagent WITH PASSWORD 'aiagent';
CREATE DATABASE aiagent OWNER aiagent;
```

> Note: Flyway migration scripts should be added to `src/main/resources/db/migration/`.
> For a quick start you can set `spring.jpa.hibernate.ddl-auto=create` temporarily.

### 4. Build and run

```bash
mvn clean package -DskipTests
java -jar target/ai-agent-tool-1.0.0-SNAPSHOT.jar
```

Open **http://localhost:8080**

---

## Usage

1. Enter a ServiceNow incident number (e.g. `INC0012345`)
2. Optionally:
   - Specify a GitHub branch and/or specific file paths to review
   - Upload application log files (`.log`, `.txt`)
   - Paste DB query results
   - Upload a wireframe or bug screenshot
3. Click **Run Analysis**
4. The agent will:
   - Fetch the ticket from ServiceNow
   - Identify and post missing fields back to the ticket
   - Pull relevant code from GitHub
   - Parse logs for ERROR/EXCEPTION lines
   - Build a structured prompt and call Ollama
   - Return a report with: Summary · Expected vs Actual · Root Cause · Recommendation · Workaround
   - Post a summary work note back to the ServiceNow incident

---

## Project Structure

```
src/main/java/com/aiagent/
├── AiAgentApplication.java
├── controller/
│   └── AgentController.java          REST + UI controller
├── service/
│   ├── AnalysisOrchestratorService.java  Async analysis pipeline
│   └── ReportParserService.java          LLM output → DTO
├── integration/
│   ├── ServiceNowClient.java
│   ├── GitHubClient.java
│   └── OllamaClient.java
└── dto/
    └── Dtos.java                         All DTOs in one file

src/main/resources/
├── application.properties
├── templates/
│   ├── index.html                        Input form
│   ├── report.html                       Analysis report
│   └── loading.html                      Polling page
└── static/
    ├── css/style.css
    └── js/agent.js
```

---

## Extending the Agent

| Need | Where |
|------|-------|
| Add Jira support | New `JiraClient` in `integration/`, inject into `AnalysisOrchestratorService` |
| Persist reports | Add a `AnalysisReport` JPA entity + repository, save in orchestrator |
| Stream LLM output | Switch `OllamaClient` to use `stream: true` + Server-Sent Events |
| Use Azure OpenAI | Replace `OllamaClient` body format with OpenAI-compatible `/v1/chat/completions` |
| Authentication | Add `spring-boot-starter-security` + configure `SecurityFilterChain` |

---

## License

MIT
