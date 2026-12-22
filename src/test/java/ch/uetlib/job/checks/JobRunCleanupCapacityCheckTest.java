package ch.uetlib.job.checks;

import static ch.uetlib.job.model.properties.JobPropertyDefinitions.CLEANUP_CHUNK_SIZE;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.properties.JobProperties;
import ch.uetlib.job.model.properties.JobPropertiesConfig;
import ch.uetlib.job.service.JobService;
import ch.uetlib.monitoring.check.models.CheckFailed;
import ch.uetlib.monitoring.check.models.CheckLevel;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

class JobRunCleanupCapacityCheckTest {

    private final JobService jobService = mock(JobService.class);
    private final JobDataService jobDataService = mock(JobDataService.class);
    private final JobRunCleanupCapacityCheck check =
            new JobRunCleanupCapacityCheck(CheckLevel.ERROR, jobService, jobDataService);

    @Test
    void passesAtTheDefaultLimit() {
        final var job = new JobClassAndId(1, "ch.uetlib.job.DefaultJob");
        when(jobService.getAllJobClassesWithId()).thenReturn(List.of(job));
        when(jobService.getProperties(job)).thenReturn(new JobProperties(List.of()));
        when(jobDataService.countJobRuns(job.id())).thenReturn(1_000L);

        assertTrue(check.check().passed());
    }

    @Test
    void reportsAllJobsOverTheirOwnLimits() {
        final var defaultJob = new JobClassAndId(1, "ch.uetlib.job.DefaultJob");
        final var customJob = new JobClassAndId(2, "ch.uetlib.job.CustomJob");
        when(jobService.getAllJobClassesWithId()).thenReturn(List.of(defaultJob, customJob));
        when(jobService.getProperties(defaultJob)).thenReturn(new JobProperties(List.of()));
        when(jobService.getProperties(customJob))
                .thenReturn(
                        new JobProperties(
                                JobPropertiesConfig.fixed(CLEANUP_CHUNK_SIZE.createProperty(20))
                                        .properties()));
        when(jobDataService.countJobRuns(defaultJob.id())).thenReturn(1_001L);
        when(jobDataService.countJobRuns(customJob.id())).thenReturn(21L);

        final var result = assertInstanceOf(CheckFailed.class, check.check());
        final var jsonMapper = JsonMapper.shared();
        final var expectedContext =
                List.of(
                        Map.of(
                                "job",
                                defaultJob.canonicalClassName(),
                                "runCount",
                                1_001L,
                                "cleanupChunkSize",
                                1_000),
                        Map.of(
                                "job",
                                customJob.canonicalClassName(),
                                "runCount",
                                21L,
                                "cleanupChunkSize",
                                20));
        assertEquals(
                jsonMapper.valueToTree(expectedContext), jsonMapper.valueToTree(result.context()));
    }
}
