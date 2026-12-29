package ch.uetlib.job.model.client.queue;

import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotNull;

/**
 * @param versionTag the entry's version
 */
public record VersionNotLiveReason(@JsonProperty(required = true) @NotNull String versionTag)
        implements JobQueuedReason {

    @Override
    public JobQueuedReasonCode code() {
        return JobQueuedReasonCode.VERSION_NOT_LIVE;
    }
}
