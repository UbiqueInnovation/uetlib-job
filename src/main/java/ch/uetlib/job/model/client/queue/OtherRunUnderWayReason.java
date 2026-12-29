package ch.uetlib.job.model.client.queue;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * @param jobRunId the run in the way
 */
public record OtherRunUnderWayReason(@JsonProperty(required = true) int jobRunId)
        implements JobQueuedReason {

    @Override
    public JobQueuedReasonCode code() {
        return JobQueuedReasonCode.OTHER_RUN_UNDER_WAY;
    }
}
