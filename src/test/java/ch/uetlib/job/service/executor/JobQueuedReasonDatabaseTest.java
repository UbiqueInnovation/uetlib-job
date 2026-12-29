package ch.uetlib.job.service.executor;

import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.*;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.ALLOW_PARALLEL_RUNS;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.RUNNER_GROUP;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

import ch.uetlib.job.data.BaseJobDatabaseTest;
import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobQueuedRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunContext;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.client.queue.JobQueuedReason;
import ch.uetlib.job.model.client.queue.OtherRunUnderWayReason;
import ch.uetlib.job.model.client.queue.RunnerGroupFullReason;
import ch.uetlib.job.model.client.queue.SimpleReason;
import ch.uetlib.job.model.client.queue.TaintsMissingReason;
import ch.uetlib.job.model.client.queue.VersionNotLiveReason;
import ch.uetlib.job.model.properties.enums.JobQueueBehavior;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.model.runner.RunnerGroup;
import ch.uetlib.job.model.runner.conditions.JobRunnerTaint;
import ch.uetlib.job.service.JobService;
import ch.uetlib.job.service.executor.runners.CurrentJobRunner;
import ch.uetlib.job.service.instance.JobDaemonRegistrationService;
import ch.uetlib.job.service.instance.JobInstanceIdentity;
import ch.uetlib.job.testjob.ProfileEnabledTestJob;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;

/**
 * Reasons over several instances that checked in to a real database, and that a full runner group
 * read from another instance's queue rows agrees with {@link CurrentJobRunner#hasCapacity} there.
 * That runner's threads need committed rows, so this cleans up after itself.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JobQueuedReasonDatabaseTest extends BaseJobDatabaseTest {

    private static final String SELF = "reason-self";
    private static final String OTHER = "reason-other";
    private static final String OLD_VERSION = "0.9.0";
    private static final RunnerGroup GROUP = new RunnerGroup("queued-reason-db", 1);

    @Autowired JobDataService jobDataService;
    @Autowired JobService jobService;
    @Autowired JobDaemonRegistrationService jobDaemonRegistrationService;
    @Autowired JdbcTemplate jobJdbcTemplate;

    private final Instant startedAt =
            Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);
    private JobClassAndId job;

    @BeforeEach
    void setUp() {
        job = jobService.jobClassAndIdOrThrow(ProfileEnabledTestJob.class);
        jobDataService.saveProperties(job.id(), List.of(RUNNER_GROUP.createProperty(GROUP)));
    }

    @AfterEach
    void cleanUp() {
        jobJdbcTemplate.update("DELETE FROM t_job_run_queue WHERE fk_job_id = ?", job.id());
        jobJdbcTemplate.update("DELETE FROM t_job_run WHERE fk_job_id = ?", job.id());
        jobJdbcTemplate.update("DELETE FROM t_job_properties WHERE fk_job_id = ?", job.id());
        jobJdbcTemplate.update("DELETE FROM t_job_daemon WHERE daemon_name LIKE 'reason-%'");
    }

    @Test
    void reasonsFollowTheVersionsAndTaintsOfTheInstancesThatCheckedIn() {
        final var old = queue(OLD_VERSION, Set.of());
        final var tainted = queue(jobService.versionTag(), Set.of("eu", "gpu"));
        final var plain = queue(jobService.versionTag(), Set.of());
        assertEquals(new VersionNotLiveReason(OLD_VERSION), reasonFor(old));
        assertEquals(taintsMissing(Map.of(SELF, List.of("eu", "gpu"))), reasonFor(tainted));
        assertEquals(new SimpleReason(WAITING_FOR_DISPATCH), reasonFor(plain));

        checkIn(OTHER, jobService.versionTag(), Set.of("gpu"));
        checkIn("reason-old", OLD_VERSION, Set.of("eu", "gpu"));

        assertEquals(new SimpleReason(UNDETERMINED), reasonFor(old));
        assertEquals(
                taintsMissing(Map.of(OTHER, List.of("eu"), SELF, List.of("eu", "gpu"))),
                reasonFor(tainted));

        checkIn(OTHER, jobService.versionTag(), Set.of("eu", "gpu"));
        assertEquals(new SimpleReason(WAITING_FOR_DISPATCH), reasonFor(tainted));
    }

    @Test
    void anotherRunUnderWayIsNamedAndTheRowIsLeftAsItWas() {
        final var run =
                jobDataService.createJobRun(
                        job.id(),
                        jobService.versionTag(),
                        JobRunnerKey.CURRENT,
                        new JobRunArguments());
        final var waiting = queue(jobService.versionTag(), Set.of());
        final var before = queueRow(waiting);

        assertEquals(new OtherRunUnderWayReason(run.id()), reasonFor(waiting));

        assertEquals(before, queueRow(waiting));
    }

    @Test
    void aFullGroupOnAnotherInstanceAgreesWithItsOwnRunnerThroughoutARun() {
        jobDataService.saveProperties(
                job.id(),
                List.of(
                        RUNNER_GROUP.createProperty(GROUP),
                        ALLOW_PARALLEL_RUNS.createProperty(true)));
        checkIn(OTHER, jobService.versionTag(), Set.of("eu"));
        final var waiting = queue(jobService.versionTag(), Set.of("eu"));
        final var otherRunner = new CurrentJobRunner(jobService);
        assertAgrees(List.of(), otherRunner, waiting);

        // As the dispatcher there does it: claim, link, hand to the runner.
        final var dispatched = queue(jobService.versionTag(), Set.of("eu"));
        assertTrue(jobDataService.claimQueuedRun(dispatched, OTHER));
        final var run =
                jobDataService.createJobRun(
                        job.id(),
                        jobService.versionTag(),
                        JobRunnerKey.CURRENT,
                        new JobRunArguments());
        assertTrue(jobDataService.setRunId(dispatched, run.id()));
        final var started = new CountDownLatch(1);
        final var finish = new CountDownLatch(1);
        try {
            assertTrue(
                    otherRunner.submit(
                            _ -> {
                                started.countDown();
                                finish.await();
                                // Not done, but not running here any more (SCHEDULING.md §4).
                                return JobRunState.SCHEDULED;
                            },
                            new JobRunContext(
                                    job,
                                    run,
                                    new JobRunArguments(),
                                    jobService.getProperties(job))));
            await().until(() -> started.getCount() == 0);
            assertAgrees(List.of(run.id()), otherRunner, waiting);
        } finally {
            finish.countDown();
        }

        await().until(() -> otherRunner.hasCapacity(GROUP));
        assertEquals(
                JobRunState.SCHEDULED,
                jobDataService.findJobRunById(run.id()).orElseThrow().latestState());
        assertAgrees(List.of(), otherRunner, waiting);
    }

    /**
     * @param occupying the runs holding the group's only thread, if any
     */
    private void assertAgrees(
            final List<Integer> occupying,
            final CurrentJobRunner runner,
            final JobQueuedRun waiting) {
        assertEquals(occupying.isEmpty(), runner.hasCapacity(GROUP));
        assertEquals(
                occupying.isEmpty()
                        ? new SimpleReason(WAITING_FOR_DISPATCH)
                        : new RunnerGroupFullReason(GROUP.identifier(), occupying),
                reasonFor(waiting));
    }

    private static JobQueuedReason taintsMissing(final Map<String, List<String>> byInstance) {
        return new TaintsMissingReason(new TreeMap<>(byInstance));
    }

    /** From a service of its own, so nothing is cached yet. */
    private JobQueuedReason reasonFor(final JobQueuedRun row) {
        return new JobQueuedReasonService(
                        jobService,
                        jobDataService,
                        jobDaemonRegistrationService,
                        new CurrentJobRunner(jobService),
                        new JobInstanceIdentity(SELF, Set.of(), startedAt))
                .reasonFor(row)
                .orElseThrow();
    }

    private void checkIn(final String name, final String version, final Set<String> taints) {
        jobDataService.checkInDaemon(name, version, taints, false, null, startedAt);
    }

    private JobQueuedRun queue(final String version, final Set<String> taints) {
        return jobDataService.queueNewRun(
                job.id(),
                null,
                version,
                new JobRunArguments(),
                Set.copyOf(taints.stream().map(JobRunnerTaint::from).toList()),
                JobQueueBehavior.ALLOW_MULTIPLE,
                false);
    }

    private Map<String, Object> queueRow(final JobQueuedRun row) {
        return jobJdbcTemplate.queryForMap(
                "SELECT queue_state, runner, fk_job_run_id, updated_at FROM t_job_run_queue"
                        + " WHERE pk_job_run_queue_id = ?",
                row.jobQueuedRunId());
    }
}
