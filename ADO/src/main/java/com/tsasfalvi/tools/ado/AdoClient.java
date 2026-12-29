package com.tsasfalvi.tools.ado;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import org.springframework.beans.factory.annotation.Value;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class AdoClient {

    private static final Logger log = LoggerFactory.getLogger(AdoClient.class);

    private final JsonHttpClient http;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String projectBaseUrl;
    private final String team;

    public AdoClient(
            @Value("${ADO_ORGANIZATION}") String organization,
            @Value("${ADO_PROJECT}") String project,
            @Value("${ADO_PAT}") String pat,
            @Value("${ADO_TEAM}") String team) {
        this.objectMapper = new ObjectMapper();
        this.projectBaseUrl = "https://dev.azure.com/" + organization + "/" + project;
        this.baseUrl = projectBaseUrl + "/_apis";
        String authHeader = "Basic " + Base64.getEncoder().encodeToString((":" + pat).getBytes());
        this.http = new JsonHttpClient("ADO API", Map.of("Authorization", authHeader));
        this.team = team;
        log.info("Initialized ADO client for {}/{}", organization, project);
    }

    public JsonNode getWorkItem(int id) throws Exception {
        String url = baseUrl + "/wit/workitems/" + id + "?api-version=7.1&$expand=all";
        return http.get(url);
    }

    public JsonNode getWorkItemComments(int id) throws Exception {
        String url = baseUrl + "/wit/workItems/" + id + "/comments?api-version=7.1-preview.4";
        return http.get(url);
    }

    public JsonNode createWorkItem(String type, String patchBody) throws Exception {
        String url = baseUrl + "/wit/workitems/$" + type + "?api-version=7.1";
        return http.post(url, patchBody, "application/json-patch+json");
    }

    public JsonNode updateWorkItem(int id, String patchBody) throws Exception {
        String url = baseUrl + "/wit/workitems/" + id + "?api-version=7.1";
        return http.patch(url, patchBody, "application/json-patch+json");
    }

    public Iteration getCurrentIteration() throws Exception {
        String team = URLEncoder.encode(this.team, StandardCharsets.UTF_8);
        String url = projectBaseUrl + "/" + team + "/_apis/work/teamsettings/iterations?$timeframe=current&api-version=7.1";
        JsonNode root = http.get(url);
        JsonNode iterations = root.path("value");
        if (iterations.isArray() && !iterations.isEmpty()) {
            JsonNode it = iterations.get(0);
            JsonNode attributes = it.path("attributes");
            return new Iteration(
                    it.path("path").asText(""),
                    attributes.path("startDate").asText(""),
                    attributes.path("finishDate").asText(""));
        }
        return new Iteration("", "", "");
    }

    public record Iteration(String path, String startDate, String finishDate) {}

    public JsonNode queryWiql(String wiql) throws Exception {
        String url = baseUrl + "/wit/wiql?api-version=7.1";
        String body = "{\"query\": " + objectMapper.writeValueAsString(wiql) + "}";
        return http.post(url, body, "application/json");
    }

    public JsonNode getWorkItemsBatch(List<Integer> ids) throws Exception {
        String idList = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        String url = baseUrl + "/wit/workitems?ids=" + idList + "&api-version=7.1&$expand=fields";
        return http.get(url);
    }

    public JsonNode getWorkItemsBatchExpanded(List<Integer> ids) throws Exception {
        String idList = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        String url = baseUrl + "/wit/workitems?ids=" + idList
                + "&api-version=7.1&$expand=all&errorPolicy=omit";
        return http.get(url);
    }

    public JsonNode addWorkItemComment(int id, String text) throws Exception {
        String url = baseUrl + "/wit/workItems/" + id + "/comments?api-version=7.1-preview.4";
        String body = objectMapper.writeValueAsString(java.util.Map.of("text", text));
        return http.post(url, body, "application/json");
    }

    public String getWorkItemApiUrl(int id) {
        return baseUrl + "/wit/workitems/" + id;
    }

}
