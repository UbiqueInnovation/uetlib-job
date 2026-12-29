package ch.uetlib.job.model.client.queue;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.SortedMap;

/**
 * @param missingTaintsByInstance the taints each live instance of the entry's version lacks, by
 *     instance name
 */
public record TaintsMissingReason(
        @JsonProperty(required = true) @NotNull
                SortedMap<String, List<String>> missingTaintsByInstance)
        implements JobQueuedReason {

    @Override
    public JobQueuedReasonCode code() {
        return JobQueuedReasonCode.TAINTS_MISSING;
    }
}
