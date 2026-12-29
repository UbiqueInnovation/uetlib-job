package ch.uetlib.job.checks;

import static ch.uetlib.job.model.properties.JobPropertyDefinitions.CLEANUP_CHUNK_SIZE;

import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.service.JobService;
import ch.uetlib.monitoring.check.StatusCheck;
import ch.uetlib.monitoring.check.models.CheckFailed;
import ch.uetlib.monitoring.check.models.CheckLevel;
import ch.uetlib.monitoring.check.models.CheckStatus;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
@Profile("!job-run")
public class JobRunCleanupCapacityCheck implements StatusCheck {

    private final CheckLevel level;
    private final JobService jobService;
    private final JobDataService jobDataService;

    public JobRunCleanupCapacityCheck(
            @Value("${ch.uetlib.job.check.run-cleanup-capacity:ERROR}") final CheckLevel level,
            final JobService jobService,
            final JobDataService jobDataService) {
        this.level = level;
        this.jobService = jobService;
        this.jobDataService = jobDataService;
    }

    @Override
    public CheckLevel level() {
        return level;
    }

    @Override
    public CheckStatus check() {
        final var overCapacity =
                jobService.getAllJobClassesWithId().stream()
                        .map(job -> {
                            final int chunkSize =
                                    jobService
                                            .getProperties(job)
                                            .get(CLEANUP_CHUNK_SIZE)
                                            .valueNonNull();
                            final var runCount = jobDataService.countJobRuns(job.id());
                            if (runCount > chunkSize) {
                                return new JobOverCleanupCapacity(
                                        job.canonicalClassName(), runCount, chunkSize);
                            }
                            return null;
                        })
                        .filter(Objects::nonNull)
                        .toList();

        if (!overCapacity.isEmpty()) {
            return new CheckFailed(
                    "Some jobs have more stored runs than one daily cleanup can delete.",
                    overCapacity);
        }

        return CheckStatus.CHECK_PASSED;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record JobOverCleanupCapacity(
            @JsonProperty(required = true) @NotBlank String job,
            @JsonProperty(required = true) @PositiveOrZero long runCount,
            @JsonProperty(required = true) @Positive int cleanupChunkSize) {}
}
