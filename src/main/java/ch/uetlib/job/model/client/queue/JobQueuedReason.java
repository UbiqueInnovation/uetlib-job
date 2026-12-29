package ch.uetlib.job.model.client.queue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import jakarta.validation.constraints.NotNull;

/** Why a queue entry is still {@code QUEUED}, with the details its {@link #code()} calls for. */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "code",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = VersionNotLiveReason.class, name = "VERSION_NOT_LIVE"),
    @JsonSubTypes.Type(value = TaintsMissingReason.class, name = "TAINTS_MISSING"),
    @JsonSubTypes.Type(value = OtherRunUnderWayReason.class, name = "OTHER_RUN_UNDER_WAY"),
    @JsonSubTypes.Type(value = RunnerGroupFullReason.class, name = "RUNNER_GROUP_FULL"),
    @JsonSubTypes.Type(
            value = SimpleReason.class,
            names = {
                "JOB_DISABLED",
                "JOB_UNKNOWN",
                "NO_DEDICATED_RUNNER",
                "WAITING_FOR_DISPATCH",
                "UNDETERMINED"
            })
})
@JsonPropertyOrder("code")
@JsonIgnoreProperties(ignoreUnknown = true)
public sealed interface JobQueuedReason
        permits VersionNotLiveReason,
                TaintsMissingReason,
                OtherRunUnderWayReason,
                RunnerGroupFullReason,
                SimpleReason {

    @NotNull
    @JsonProperty(required = true)
    JobQueuedReasonCode code();
}
