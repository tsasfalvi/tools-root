package toolsroot.ado;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
    public record LastLoggedDayResult(LocalDate lastLoggedDay, String week, int entriesInWeek) {}
    public record WorklogEntry(String date, int minutes, String ticketId, String description, String timeType) {}
    public record DailyWorklogSummary(
            LocalDate date,
            List<WorklogEntry> entries,
            int totalMinutes,
            double totalHours
    ) {}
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
    public LastLoggedDayResult getLastLoggedDayInRecentWeeks() throws Exception {
        LocalDate today = LocalDate.now();
        for (int weekOffset = 0; weekOffset <= 5; weekOffset++) {
            LocalDate target = today.minusWeeks(weekOffset);
            String week = toIsoWeek(target);
            String url = baseUrl + "/query?week=" + week + "&createdBy=" + URLEncoder.encode(userMakingChange, StandardCharsets.UTF_8);
            log.info("Querying timelog week {} (offset={})", week, weekOffset);
            JsonNode weekEntries = http.get(url);
            if (!weekEntries.isArray()) {
                throw new RuntimeException("Unexpected TimeLog query response: expected JSON array for week " + week);
            }
            if (weekEntries.isEmpty()) {
                continue;
            }
            LocalDate latest = null;
            int parsedCount = 0;
            for (JsonNode entry : weekEntries) {
                String rawDate = entry.path("date").asText("");
                if (rawDate.length() < 10) {
                    continue;
                }
                try {
                    LocalDate candidate = LocalDate.parse(rawDate.substring(0, 10));
                    parsedCount++;
                    if (latest == null || candidate.isAfter(latest)) {
                        latest = candidate;
                    }
                } catch (DateTimeParseException e) {
                    log.warn("Skipping malformed timelog date '{}' in week {}", rawDate, week);
                }
            }
            if (latest != null) {
                return new LastLoggedDayResult(latest, week, parsedCount);
            }
        }
        throw new IllegalStateException("No timelog result in the last 5 weeks.");
    }
    /**
     * Fetch all worklogs for a given ISO week and return them structured per day.
     * Returns entries organized by LocalDate with daily totals computed.
     */
    public List<DailyWorklogSummary> getWorklogsForWeek(String isoWeek) throws Exception {
        String url = baseUrl + "/query?week=" + isoWeek + "&createdBy=" + URLEncoder.encode(userMakingChange, StandardCharsets.UTF_8);
        log.info("Fetching worklogs for week {}", isoWeek);
        JsonNode weekEntries = http.get(url);
        if (!weekEntries.isArray()) {
            throw new RuntimeException("Unexpected TimeLog query response: expected JSON array for week " + isoWeek);
        }
        Map<LocalDate, List<WorklogEntry>> byDate = new TreeMap<>();
        for (JsonNode entry : weekEntries) {
            String rawDate = entry.path("date").asText("");
            if (rawDate.length() < 10) {
                continue;
            }
            LocalDate entryDate;
            try {
                entryDate = LocalDate.parse(rawDate.substring(0, 10));
            } catch (DateTimeParseException e) {
                log.warn("Skipping malformed timelog date '{}' in week {}", rawDate, isoWeek);
                continue;
            }
            int minutes = entry.path("minutes").asInt(0);
            String ticketId = entry.path("workItemId").asText("");
            String description = entry.path("comment").asText("");
            String timeType = entry.path("timeTypeDescription").asText("Implementation");
            WorklogEntry wl = new WorklogEntry(rawDate.substring(0, 10), minutes, ticketId, description, timeType);
            byDate.computeIfAbsent(entryDate, k -> new ArrayList<>()).add(wl);
        }
        List<DailyWorklogSummary> result = new ArrayList<>();
        for (Map.Entry<LocalDate, List<WorklogEntry>> e : byDate.entrySet()) {
            int totalMin = e.getValue().stream().mapToInt(w -> w.minutes()).sum();
            double totalHrs = totalMin / 60.0;
            result.add(new DailyWorklogSummary(e.getKey(), e.getValue(), totalMin, totalHrs));
        }
        log.info("Fetched {} days of worklogs for week {}", result.size(), isoWeek);
        return result;
    }
    /**
     * Fetch worklogs for a date range and return them structured per day.
     * Queries all ISO weeks that overlap the range.
     */
    public List<DailyWorklogSummary> getWorklogsForDateRange(LocalDate startDate, LocalDate endDate) throws Exception {
        log.info("Fetching worklogs for date range {} to {}", startDate, endDate);
        Map<LocalDate, List<WorklogEntry>> byDate = new TreeMap<>();
        // Collect all ISO weeks that overlap the range
        LocalDate current = startDate;
        while (!current.isAfter(endDate)) {
            String isoWeek = toIsoWeek(current);
            log.info("Querying week {}", isoWeek);
            String url = baseUrl + "/query?week=" + isoWeek + "&createdBy=" + URLEncoder.encode(userMakingChange, StandardCharsets.UTF_8);
            JsonNode weekEntries = http.get(url);
            if (weekEntries.isArray()) {
                for (JsonNode entry : weekEntries) {
                    String rawDate = entry.path("date").asText("");
                    if (rawDate.length() < 10) {
                        continue;
                    }
                    LocalDate entryDate;
                    try {
                        entryDate = LocalDate.parse(rawDate.substring(0, 10));
                    } catch (DateTimeParseException e) {
                        log.warn("Skipping malformed timelog date '{}'", rawDate);
                        continue;
                    }
                    if (entryDate.isBefore(startDate) || entryDate.isAfter(endDate)) {
                        continue; // outside the requested range
                    }
                    int minutes = entry.path("minutes").asInt(0);
                    String ticketId = entry.path("workItemId").asText("");
                    String description = entry.path("comment").asText("");
                    String timeType = entry.path("timeTypeDescription").asText("Implementation");
                    WorklogEntry wl = new WorklogEntry(rawDate.substring(0, 10), minutes, ticketId, description, timeType);
                    byDate.computeIfAbsent(entryDate, k -> new ArrayList<>()).add(wl);
                }
            }
            current = current.plusWeeks(1);
        }
        List<DailyWorklogSummary> result = new ArrayList<>();
        for (Map.Entry<LocalDate, List<WorklogEntry>> e : byDate.entrySet()) {
            int totalMin = e.getValue().stream().mapToInt(w -> w.minutes()).sum();
            double totalHrs = totalMin / 60.0;
            result.add(new DailyWorklogSummary(e.getKey(), e.getValue(), totalMin, totalHrs));
        }
        log.info("Fetched {} days of worklogs for date range {} to {}", result.size(), startDate, endDate);
        return result;
    }
    private static String toIsoWeek(LocalDate date) {
        int weekBasedYear = date.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR);
        int week = date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        return String.format("%04d-W%02d", weekBasedYear, week);
    }
}
