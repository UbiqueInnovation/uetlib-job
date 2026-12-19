package ch.uetlib.job.data.service;

import static org.junit.jupiter.api.Assertions.*;

import ch.uetlib.job.data.BaseJobDatabaseTest;
import ch.uetlib.job.data.repository.JobPropertyRepository;
import ch.uetlib.job.model.entity.JobPropertyEntity;
import ch.uetlib.job.service.inputs.JobRunInputManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

/** Which saved properties of keys this version doesn't know the nightly cleanup deletes. */
class JobPropertyCleanupDatabaseTest extends BaseJobDatabaseTest {

    private static final int TEST_JOB_ID = 1;

    @Autowired JobDataService jobDataService;
    @Autowired JobPropertyRepository jobPropertyRepository;
    @Autowired JdbcTemplate jobJdbcTemplate;
    @MockitoBean JobRunInputManager jobRunInputManager;

    @Test
    void deletesUnknownPropertiesOnlyOnceUnchangedFor90Days() {
        save("SOME_REMOVED_PROPERTY");
        save("ALLOW_PARALLEL_RUNS");
        jobJdbcTemplate.update(
                "UPDATE t_job_properties SET updated_at = ? WHERE fk_job_id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(91))),
                TEST_JOB_ID);
        // Saved since, e.g. by a newer version during a rollout.
        save("SOME_FUTURE_PROPERTY");

        jobDataService.clearUnknownJobProperties();

        assertFalse(isSaved("SOME_REMOVED_PROPERTY"));
        assertTrue(isSaved("ALLOW_PARALLEL_RUNS"));
        assertTrue(isSaved("SOME_FUTURE_PROPERTY"));
    }

    private void save(final String key) {
        final var entity = new JobPropertyEntity();
        ReflectionTestUtils.setField(entity, "jobId", TEST_JOB_ID);
        ReflectionTestUtils.setField(entity, "key", key);
        ReflectionTestUtils.setField(entity, "value", "true");
        jobPropertyRepository.saveAndFlush(entity);
    }

    private boolean isSaved(final String key) {
        return jobPropertyRepository.findByJobIdAndKey(TEST_JOB_ID, key).isPresent();
    }
}
