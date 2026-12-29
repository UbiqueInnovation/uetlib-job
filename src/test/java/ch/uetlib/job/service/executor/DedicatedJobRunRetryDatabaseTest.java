package ch.uetlib.job.service.executor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.uetlib.job.data.BaseJobDatabaseTest;
import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunContext;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.RetryTriggerContext;
import ch.uetlib.job.model.entity.JobRunEntity;
import ch.uetlib.job.model.executer.SuccessfulSubmissionResult;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.model.triggers.RetryTrigger;
import ch.uetlib.job.model.triggers.TriggerType;
import ch.uetlib.job.service.JobService;
import ch.uetlib.job.service.executor.runners.JobRunner;
import ch.uetlib.job.service.inputs.JobRunInputManager;
import ch.uetlib.job.service.instance.JobInstanceIdentity;
import ch.uetlib.job.service.triggers.RetryTriggerService;
import ch.uetlib.job.testjob.ProfileEnabledTestJob;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Retries of a job on {@code DEDICATED_K8S_JOB}: the dispatching application stores the run, and
 * the pod it starts picks that run up knowing only what its command line carries.
 */
class DedicatedJobRunRetryDatabaseTest extends BaseJobDatabaseTest {

    private static final int MAX_RETRIES = 2;
    private static final Duration BACKOFF = Duration.ofMinutes(1);

    @Autowired JobService jobService;
    @Autowired JobDataService jobDataService;
    @Autowired TestEntityManager entityManager;
    @MockitoBean JobRunInputManager jobRunInputManager;

    private final List<JobRunContext> contextsInPod = new ArrayList<>();

    @Test
    void aFailingDedicatedRunIsRetriedAtMostMaxRetriesTimes() {
        final var retries = new ArrayList<JobRunArguments>();
        final var retryTriggerService = new RetryTriggerService(jobDataService);
        retryTriggerService.addTrigger(
                1,
                new RetryTrigger(MAX_RETRIES, BACKOFF),
                jobService.jobClassAndIdOrThrow(ProfileEnabledTestJob.class),
                retries::add);

        final var firstRunId =
                runAndFailInPod(new JobRunArguments(false, TriggerType.CRON, null, null, null));
        // One evaluation more than there are retries, which must not request another one.
        for (var evaluation = 1; evaluation <= MAX_RETRIES + 1; evaluation++) {
            final var retriesBefore = retries.size();
            retryTriggerService.checkJobRuns();
            if (retries.size() > retriesBefore) {
                runAndFailInPod(retries.getLast());
            }
        }

        assertEquals(
                List.of(
                        new RetryTriggerContext(1, MAX_RETRIES, firstRunId),
                        new RetryTriggerContext(2, MAX_RETRIES, firstRunId)),
                retries.stream().map(JobRunArguments::triggerContext).toList());
        assertEquals(
                List.of(TriggerType.CRON, TriggerType.RETRY, TriggerType.RETRY),
                contextsInPod.stream().map(context -> context.arguments().triggerType()).toList(),
                "the job sees in its pod what triggered the run");
    }

    /** Dispatches a run to a pod, in which it fails longer ago than the retry backoff. */
    private int runAndFailInPod(final JobRunArguments arguments) {
        final var job = jobService.jobClassAndIdOrThrow(ProfileEnabledTestJob.class);
        // May run in parallel, as the seeded unfinished runs can belong to this job.
        final var queuedRun = jobService.tryQueueNewRun(job, arguments, true).run();

        final var result = executorService(this::startPod).submit(queuedRun, true);

        final var jobRunId = assertInstanceOf(SuccessfulSubmissionResult.class, result).jobRunId();
        jobService.updateJobRunState(
                jobService.getJobRun(jobRunId), JobRunState.ERROR, Instant.now());
        entityManager
                .find(JobRunEntity.class, jobRunId)
                .setFinishedAt(Instant.now().minus(BACKOFF.multipliedBy(2)));
        // The latest runs are read from a view, which Hibernate neither flushes for nor refreshes.
        entityManager.flush();
        entityManager.clear();
        return jobRunId;
    }

    /** What {@code JobApplication} does for {@code --job <class> --run <id>}. */
    private boolean startPod(final JobRunContext dispatched) {
        final var result =
                executorService(contextsInPod::add)
                        .submitDedicatedJobRun(
                                ProfileEnabledTestJob.class,
                                new JobRunArguments(),
                                dispatched.jobRun().id());
        return result instanceof SuccessfulSubmissionResult;
    }

    private JobExecutorService executorService(final Predicate<JobRunContext> onSubmit) {
        final var runner = mock(JobRunner.class);
        when(runner.key()).thenReturn(JobRunnerKey.DEDICATED_K8S_JOB);
        when(runner.submit(any(), any()))
                .thenAnswer(invocation -> onSubmit.test(invocation.getArgument(1)));
        return new JobExecutorService(
                jobService,
                new JobInstanceIdentity("test-instance", Set.of(), Instant.now()),
                List.of(runner));
    }
}
