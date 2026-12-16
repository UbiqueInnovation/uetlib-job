package ch.uetlib.job.data.service;

import static org.junit.jupiter.api.Assertions.*;

import ch.uetlib.job.data.BaseJobDatabaseTest;
import ch.uetlib.job.model.JobQueuedRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.properties.enums.JobQueueBehavior;
import ch.uetlib.job.model.queue.JobRunQueueState;
import ch.uetlib.job.service.inputs.JobRunInputManager;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Queue deletes racing a claim from another transaction, on every database. Needs committed rows
 * and two connections, so - unlike {@link JobQueuedRunDatabaseTest} - runs without a test
 * transaction and cleans up after itself.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JobQueuedRunConcurrencyDatabaseTest extends BaseJobDatabaseTest {

    private static final int TEST_JOB_ID = 1;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired JobDataService jobDataService;
    @Autowired JdbcTemplate jobJdbcTemplate;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean JobRunInputManager jobRunInputManager;

    @AfterEach
    void deleteQueueRows() {
        jobJdbcTemplate.update("DELETE FROM t_job_run_queue WHERE fk_job_id = ?", TEST_JOB_ID);
    }

    @Test
    void replaceRunNeverDeletesARowClaimedWhileItLooksForWaitingRows() throws Exception {
        // REPLACE_RUN finds the waiting row while it is still QUEUED, but a runner's claim of it
        // commits before the delete gets the row. A load-then-remove-by-id delete then removes
        // the now CLAIMED row, orphaning the run being submitted from it.
        final var waiting = queue(JobQueueBehavior.ALLOW_MULTIPLE);
        final var claimNotYetCommitted = new CountDownLatch(1);
        final var commitClaim = new CountDownLatch(1);

        try (final var executor = Executors.newFixedThreadPool(2)) {
            final var claim =
                    executor.submit(() ->
                            new TransactionTemplate(transactionManager)
                                    .execute(_ -> {
                                        final var claimed =
                                                jobDataService.claimQueuedRun(waiting, "runner-a");
                                        claimNotYetCommitted.countDown();
                                        await(commitClaim);
                                        return claimed;
                                    }));
            await(claimNotYetCommitted);

            final var replacement = executor.submit(() -> queue(JobQueueBehavior.REPLACE_RUN));
            awaitATransactionWaitingOnARowLock();
            commitClaim.countDown();

            assertEquals(Boolean.TRUE, claim.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
            final var newlyQueued = replacement.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);

            assertEquals(
                    JobRunQueueState.CLAIMED.name(),
                    stateOf(waiting.jobQueuedRunId()),
                    "a row claimed while REPLACE_RUN looked for waiting rows must survive");
            assertEquals(JobRunQueueState.QUEUED.name(), stateOf(newlyQueued.jobQueuedRunId()));
        }
    }

    private JobQueuedRun queue(final JobQueueBehavior queueBehavior) {
        return jobDataService.queueNewRun(
                TEST_JOB_ID, null, "1.0.0", new JobRunArguments(), Set.of(), queueBehavior, false);
    }

    /** The row's state, or {@code null} once it is gone. */
    private @Nullable String stateOf(final int jobQueuedRunId) {
        return jobJdbcTemplate
                .queryForList(
                        "SELECT queue_state FROM t_job_run_queue WHERE pk_job_run_queue_id = ?",
                        String.class,
                        jobQueuedRunId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * Waits until the second transaction blocks on the row the first one holds, so the claim
     * commits only once the delete is already under way. Falls back to a fixed pause where the
     * database user may not read lock waits.
     */
    private void awaitATransactionWaitingOnARowLock() throws InterruptedException {
        final var product =
                Objects.requireNonNull(
                                jobJdbcTemplate.execute(
                                        (ConnectionCallback<String>)
                                                c -> c.getMetaData().getDatabaseProductName()))
                        .toLowerCase(Locale.ROOT);
        final var lockWaitsSql =
                product.contains("postgres")
                        ? "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                        : "SELECT count(*) FROM information_schema.innodb_trx"
                                + " WHERE trx_state = 'LOCK WAIT'";
        final var deadline = Instant.now().plus(TIMEOUT);
        try {
            while (Instant.now().isBefore(deadline)) {
                final var waiting = jobJdbcTemplate.queryForObject(lockWaitsSql, Long.class);
                if (waiting != null && waiting > 0) {
                    return;
                }
                Thread.sleep(20);
            }
            fail("the REPLACE_RUN delete never waited on the claimed row's lock");
        } catch (final DataAccessException _) {
            Thread.sleep(1_000);
        }
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
