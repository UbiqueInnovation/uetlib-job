package ch.uetlib.job.model.client.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

class JobQueuedReasonTest {

    private static final JsonMapper MAPPER =
            JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    @ParameterizedTest
    @EnumSource
    void everyCodeIsWrittenWithItsDetailsOnlyAndReadBack(final JobQueuedReasonCode code) {
        final var reason = reasonOf(code);
        final var details =
                switch (code) {
                    case VERSION_NOT_LIVE ->
                            """
                            ,"versionTag":"1.0.0\"\
                            """;
                    case TAINTS_MISSING ->
                            """
                            ,"missingTaintsByInstance":{"pod-a":["eu","gpu"],"pod-b":["eu"]}\
                            """;
                    case OTHER_RUN_UNDER_WAY ->
                            """
                            ,"jobRunId":7\
                            """;
                    case RUNNER_GROUP_FULL ->
                            """
                            ,"runnerGroup":"default","occupyingJobRunIds":[7,8]\
                            """;
                    default -> "";
                };

        final var json = MAPPER.writeValueAsString(reason);

        assertEquals("{\"code\":\"" + code + "\"" + details + "}", json);
        assertEquals(reason, MAPPER.readValue(json, JobQueuedReason.class));
    }

    private static JobQueuedReason reasonOf(final JobQueuedReasonCode code) {
        return switch (code) {
            case VERSION_NOT_LIVE -> new VersionNotLiveReason("1.0.0");
            case TAINTS_MISSING ->
                    new TaintsMissingReason(
                            new TreeMap<>(
                                    Map.of("pod-b", List.of("eu"), "pod-a", List.of("eu", "gpu"))));
            case OTHER_RUN_UNDER_WAY -> new OtherRunUnderWayReason(7);
            case RUNNER_GROUP_FULL -> new RunnerGroupFullReason("default", List.of(7, 8));
            case JOB_DISABLED,
                    JOB_UNKNOWN,
                    NO_DEDICATED_RUNNER,
                    WAITING_FOR_DISPATCH,
                    UNDETERMINED ->
                    new SimpleReason(code);
        };
    }
}
