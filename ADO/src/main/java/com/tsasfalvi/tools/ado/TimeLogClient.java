package com.tsasfalvi.tools.ado;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class TimeLogClient {

    private static final Logger log = LoggerFactory.getLogger(TimeLogClient.class);

    private final JsonHttpClient http;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String projectId;
    private final String userId;
    private final String userName;
    private final String userMakingChange;

    public TimeLogClient(
            @Value("${TIMELOG_BASE_URL}") String baseUrl,
            @Value("${TIMELOG_API_KEY}") String apiKey,
            @Value("${TIMELOG_PROJECT_ID}") String projectId,
            @Value("${TIMELOG_USER_ID}") String userId,
            @Value("${TIMELOG_USER_NAME}") String userName,
            @Value("${TIMELOG_USER_MAKING_CHANGE}") String userMakingChange) {
        this.objectMapper = new ObjectMapper();
        this.http = new JsonHttpClient("TimeLog API", Map.of("x-functions-key", apiKey));
        this.baseUrl = baseUrl;
        this.projectId = projectId;
        this.userId = userId;
        this.userName = userName;
        this.userMakingChange = userMakingChange;
        log.info("Initialized TimeLogClient for project {}", projectId);
    }

    public JsonNode getTimeTypes() throws Exception {
        String url = baseUrl + "/timetype/project/" + projectId;
        return http.get(url);
    }

    public JsonNode addTimeLog(int workItemId, String date, int minutes, String timeTypeDescription, String comment) throws Exception {
        // TIMELOG_BASE_URL is the full time-log endpoint (already ends in .../{projectId}/timelog),
        // so post to it directly.
        String url = baseUrl;
        ObjectNode body = objectMapper.createObjectNode();
        body.put("comment", comment);
        body.put("minutes", minutes);
        body.put("timeTypeDescription", timeTypeDescription);
        body.put("date", date);
        body.put("workItemId", workItemId);
        body.put("userName", userName);
        body.put("userId", userId);
        body.put("projectId", projectId);
        body.put("userMakingChange", userMakingChange);
        return http.post(url, objectMapper.writeValueAsString(body), "application/json");
    }

}
