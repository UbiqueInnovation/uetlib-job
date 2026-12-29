package ch.uetlib.job.model.client.queue;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * @param runnerGroup the group's identifier
 * @param occupyingJobRunIds the runs holding the group's threads on the instances that could take
 *     the entry
 */
public record RunnerGroupFullReason(
        @JsonProperty(required = true) @NotNull String runnerGroup,
        @JsonProperty(required = true) @NotNull List<Integer> occupyingJobRunIds)
        implements JobQueuedReason {

    @Override
    public JobQueuedReasonCode code() {
        return JobQueuedReasonCode.RUNNER_GROUP_FULL;
    }
}
