package toolsroot.ado;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdoChangedWorkItemsTest {

    private static final String ME = "me-id";
    private static final String SINCE = "2026-10-05";

    @Mock
    AdoClient adoClient;
    @Mock
    TimeLogClient timeLogClient;

    private AdoTools adoTools;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        adoTools = new AdoTools(adoClient, timeLogClient);
        adoTools.setZone(ZoneOffset.UTC);
    }

    @Test
    void boardReorderOnly_isExcludedAndReportedAsIgnored() throws Exception {
        givenCandidates(101);
        when(adoClient.getWorkItemUpdates(101)).thenReturn(List.of(
                update(ME, "2026-10-06T08:00:00Z",
                        "\"Microsoft.VSTS.Common.StackRank\":{\"oldValue\":1.0,\"newValue\":2.0},"
                                + "\"System.BoardColumn\":{\"oldValue\":\"A\",\"newValue\":\"B\"}")));

        String result = adoTools.my_changed_work_items(SINCE);

        assertThat(result)
                .contains("(0 of 1 candidates)")
                .contains("None of the candidates has a meaningful change by you.")
                .contains("Ignored fields:")
                .contains("Microsoft.VSTS.Common.StackRank")
                .contains("System.BoardColumn")
                .doesNotContain("**#101**");
        verify(adoClient, never()).getWorkItemsBatch(any());
    }

    @Test
    void stateChange_isIncludedWithSummary() throws Exception {
        givenCandidates(102);
        when(adoClient.getWorkItemUpdates(102)).thenReturn(List.of(
                update(ME, "2026-10-06T08:00:00Z",
                        "\"System.State\":{\"oldValue\":\"New\",\"newValue\":\"Active\"},"
                                + "\"Microsoft.VSTS.Common.StackRank\":{\"oldValue\":1.0,\"newValue\":2.0}")));
        when(adoClient.getWorkItemsBatch(List.of(102))).thenReturn(batch(102, "Story", "Active"));

        String result = adoTools.my_changed_work_items(SINCE);

        assertThat(result)
                .contains("(1 of 1 candidates)")
                .contains("- User Story **#102** Story [Active]: State: New → Active")
                .contains("Microsoft.VSTS.Common.StackRank");
    }

    @Test
    void otherUsersChangeAndMyChangeBeforeSince_areExcluded() throws Exception {
        givenCandidates(103);
        when(adoClient.getWorkItemUpdates(103)).thenReturn(List.of(
                update(ME, "2026-10-01T08:00:00Z",
                        "\"System.State\":{\"oldValue\":\"New\",\"newValue\":\"Active\"}"),
                update("someone-else", "2026-10-06T08:00:00Z",
                        "\"System.State\":{\"oldValue\":\"Active\",\"newValue\":\"Done\"}")));

        assertThat(adoTools.my_changed_work_items(SINCE)).contains("(0 of 1 candidates)");
    }

    @Test
    void commentOnly_isIncluded() throws Exception {
        givenCandidates(104);
        when(adoClient.getWorkItemUpdates(104)).thenReturn(List.of(mapper.readTree(
                "{\"revisedBy\":{\"id\":\"" + ME + "\"},\"revisedDate\":\"9999-01-01T00:00:00Z\","
                        + "\"commentVersionRef\":{\"commentId\":7},"
                        + "\"fields\":{\"System.ChangedDate\":{\"newValue\":\"2026-10-06T09:00:00Z\"}}}")));
        when(adoClient.getWorkItemsBatch(List.of(104))).thenReturn(batch(104, "Commented", "Active"));

        assertThat(adoTools.my_changed_work_items(SINCE))
                .contains("**#104** Commented [Active]: comment");
    }

    @Test
    void planningFields_areAlwaysIgnored() throws Exception {
        givenCandidates(105);
        when(adoClient.getWorkItemUpdates(105)).thenReturn(List.of(
                update(ME, "2026-10-06T08:00:00Z",
                        "\"System.IterationPath\":{\"oldValue\":\"S1\",\"newValue\":\"S2\"},"
                                + "\"System.AreaPath\":{\"oldValue\":\"A\",\"newValue\":\"B\"},"
                                + "\"System.Tags\":{\"oldValue\":\"old\",\"newValue\":\"new\"}")));

        assertThat(adoTools.my_changed_work_items(SINCE))
                .contains("(0 of 1 candidates)")
                .contains("Ignored fields:")
                .contains("System.IterationPath")
                .contains("System.AreaPath")
                .contains("System.Tags")
                .doesNotContain("**#105**");
    }

    @Test
    void blockedFlag_isIncluded() throws Exception {
        givenCandidates(106);
        when(adoClient.getWorkItemUpdates(106)).thenReturn(List.of(
                update(ME, "2026-10-06T08:00:00Z", "\"Custom.Blockedbol\":{\"newValue\":true}")));
        when(adoClient.getWorkItemsBatch(List.of(106))).thenReturn(batch(106, "Stuck", "Active"));

        assertThat(adoTools.my_changed_work_items(SINCE))
                .contains("**#106** Stuck [Active]: Blockedbol: (none) → true");
    }

    @Test
    void changesAreGroupedPerDay() throws Exception {
        givenCandidates(107);
        when(adoClient.getWorkItemUpdates(107)).thenReturn(List.of(
                update(ME, "2026-10-06T08:00:00Z",
                        "\"System.State\":{\"oldValue\":\"New\",\"newValue\":\"Active\"}"),
                update(ME, "2026-10-07T09:00:00Z",
                        "\"System.State\":{\"oldValue\":\"Active\",\"newValue\":\"Done\"}")));
        when(adoClient.getWorkItemsBatch(List.of(107))).thenReturn(batch(107, "Two days", "Done"));

        String result = adoTools.my_changed_work_items(SINCE);

        assertThat(result)
                .contains("## 2026-10-06 (Tue)\n- User Story **#107** Two days [Done]: State: New → Active\n")
                .contains("## 2026-10-07 (Wed)\n- User Story **#107** Two days [Done]: State: Active → Done\n");
        assertThat(result.indexOf("## 2026-10-06")).isLessThan(result.indexOf("## 2026-10-07"));
    }

    @Test
    void dayBoundaryUsesConfiguredZone() throws Exception {
        adoTools.setZone(ZoneId.of("Europe/Budapest"));
        givenCandidates(108);
        // 22:30 UTC on the 6th is 00:30 on the 7th in Budapest (UTC+2 until 25 Oct)
        when(adoClient.getWorkItemUpdates(108)).thenReturn(List.of(
                update(ME, "2026-10-06T22:30:00Z",
                        "\"System.State\":{\"oldValue\":\"New\",\"newValue\":\"Active\"}")));
        when(adoClient.getWorkItemsBatch(List.of(108))).thenReturn(batch(108, "Late", "Active"));

        assertThat(adoTools.my_changed_work_items(SINCE))
                .contains("## 2026-10-07 (Wed)")
                .doesNotContain("## 2026-10-06");
    }

    @Test
    void creation_collapsesToCreated() throws Exception {
        givenCandidates(109);
        when(adoClient.getWorkItemUpdates(109)).thenReturn(List.of(
                mapper.readTree("{\"rev\":1,\"revisedBy\":{\"id\":\"" + ME + "\"},"
                        + "\"revisedDate\":\"2026-10-06T08:00:00Z\",\"fields\":{"
                        + "\"System.ChangedDate\":{\"newValue\":\"2026-10-06T08:00:00Z\"},"
                        + "\"System.State\":{\"newValue\":\"New\"},"
                        + "\"Microsoft.VSTS.Common.Priority\":{\"newValue\":2}}}"),
                update(ME, "2026-10-07T09:00:00Z",
                        "\"System.State\":{\"oldValue\":\"New\",\"newValue\":\"Implementing\"}")));
        when(adoClient.getWorkItemsBatch(List.of(109))).thenReturn(batch(109, "Born", "Implementing"));

        assertThat(adoTools.my_changed_work_items(SINCE))
                .contains("## 2026-10-06 (Tue)\n- User Story **#109** Born [Implementing]: created\n")
                .contains("## 2026-10-07 (Wed)\n- User Story **#109** Born [Implementing]: State: New → Implementing\n")
                .doesNotContain("Priority");
    }

    @Test
    void invalidSince_returnsErrorWithoutQuerying() throws Exception {
        assertThat(adoTools.my_changed_work_items("yesterday"))
                .startsWith("Error: 'since' must be in YYYY-MM-DD format.");
        verify(adoClient, never()).queryWiql(anyString());
    }

    private void givenCandidates(int... ids) throws Exception {
        when(adoClient.getAuthenticatedUserId()).thenReturn(ME);
        StringBuilder items = new StringBuilder();
        for (int id : ids) {
            items.append(items.length() == 0 ? "" : ",").append("{\"id\":").append(id).append("}");
        }
        when(adoClient.queryWiql(anyString())).thenReturn(mapper.readTree("{\"workItems\":[" + items + "]}"));
    }

    /** An /updates entry; the latest real-world revision reports revisedDate=9999, so only System.ChangedDate is reliable. */
    private JsonNode update(String userId, String changedDate, String fieldsJson) throws Exception {
        return mapper.readTree("{\"revisedBy\":{\"id\":\"" + userId + "\"},\"revisedDate\":\"9999-01-01T00:00:00Z\","
                + "\"fields\":{\"System.ChangedDate\":{\"newValue\":\"" + changedDate + "\"},"
                + fieldsJson + "}}");
    }

    private JsonNode batch(int id, String title, String state) throws Exception {
        return mapper.readTree("{\"value\":[{\"id\":" + id + ",\"fields\":{\"System.WorkItemType\":\"User Story\","
                + "\"System.Title\":\"" + title + "\",\"System.State\":\"" + state + "\"}}]}");
    }
}
