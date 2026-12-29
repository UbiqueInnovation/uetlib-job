package ch.uetlib.job.service.executor;

import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.*;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.ALLOW_PARALLEL_RUNS;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.FORCE_RUN_OVERRIDES_ALLOW_PARALLEL_RUNS;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.RUNNER;
import static ch.uetlib.job.model.properties.JobPropertyDefinitions.RUNNER_GROUP;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobDaemon;
import ch.uetlib.job.model.JobQueuedRun;
import ch.uetlib.job.model.JobRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.client.queue.JobQueuedReason;
import ch.uetlib.job.model.client.queue.JobQueuedReasonCode;
import ch.uetlib.job.model.client.queue.OtherRunUnderWayReason;
import ch.uetlib.job.model.client.queue.RunnerGroupFullReason;
import ch.uetlib.job.model.client.queue.SimpleReason;
import ch.uetlib.job.model.client.queue.TaintsMissingReason;
import ch.uetlib.job.model.client.queue.VersionNotLiveReason;
import ch.uetlib.job.model.properties.JobProperties;
import ch.uetlib.job.model.properties.JobProperty;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.model.queue.JobRunQueueState;
import ch.uetlib.job.model.runner.RunnerGroup;
import ch.uetlib.job.model.runner.conditions.JobRunnerTaint;
import ch.uetlib.job.service.JobService;
import ch.uetlib.job.service.executor.runners.CurrentJobRunner;
import ch.uetlib.job.service.executor.runners.CurrentRunnerItem;
import ch.uetlib.job.service.instance.JobDaemonRegistrationService;
import ch.uetlib.job.service.instance.JobInstanceIdentity;
import ch.uetlib.job.testjob.TestJob;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Every reason, decided over several live instances: this one ({@code self}, version {@code 1.0.0},
 * taint {@code gpu}) and those each test adds.
 */
class JobQueuedReasonServiceTest {

    private static final String SELF = "self";
    private static final String VERSION = "1.0.0";
    private static final String OTHER_VERSION = "2.0.0";
    private static final Instant STARTED_AT = Instant.now().minusSeconds(3600);

    private static final JobClassAndId JOB = new JobClassAndId(1, TestJob.class);
    private static final JobClassAndId OTHER_JOB = new JobClassAndId(2, "ch.uetlib.job.OtherJob");
    private static final RunnerGroup GROUP = new RunnerGroup("queued-reason", 2);

    private final JobService jobService = mock(JobService.class);
    private final JobDataService jobDataService = mock(JobDataService.class);
    private final JobDaemonRegistrationService daemons = mock(JobDaemonRegistrationService.class);
    private final CurrentJobRunner currentJobRunner = mock(CurrentJobRunner.class);
    private final JobInstanceIdentity identity =
            new JobInstanceIdentity(SELF, Set.of("gpu"), STARTED_AT);

    private final List<JobDaemon> liveDaemons = new ArrayList<>();
    private final List<JobRun> runsUnderWay = new ArrayList<>();
    private final List<JobQueuedRun> runningRows = new ArrayList<>();

    private final JobQueuedReasonService service;

    JobQueuedReasonServiceTest() {
        when(jobService.versionTag()).thenReturn(VERSION);
        when(jobService.findJobById(JOB.id())).thenReturn(Optional.of(JOB));
        when(jobService.findJobById(OTHER_JOB.id())).thenReturn(Optional.of(OTHER_JOB));
        when(jobService.isEnabled(any())).thenReturn(true);
        when(jobService.getLastJobRun(anyInt())).thenReturn(Optional.empty());
        stubProperties(RUNNER_GROUP.createProperty(GROUP));
        when(currentJobRunner.hasCapacity(any())).thenReturn(true);
        when(daemons.liveDaemons()).thenReturn(liveDaemons);
        when(jobDataService.findQueuedRunsByState(JobRunQueueState.RUNNING))
                .thenReturn(runningRows);
        when(jobDataService.findJobRunByStates(JobRunState.RUNNING_STATES))
                .thenReturn(runsUnderWay);
        service =
                new JobQueuedReasonService(
                        jobService, jobDataService, daemons, currentJobRunner, identity);
    }

    @ParameterizedTest
    @EnumSource(value = JobRunQueueState.class, names = "QUEUED", mode = EnumSource.Mode.EXCLUDE)
    void onlyAQueuedRowHasAReason(final JobRunQueueState state) {
        assertTrue(service.reasonFor(row().state(state).build()).isEmpty());
    }

    @Test
    void aRowNothingBlocksWaitsForDispatch() {
        assertReason(WAITING_FOR_DISPATCH, row());
    }

    @Test
    void aRowOfAVersionNoLiveInstanceRunsNamesTheVersionAsTheReason() {
        liveDaemon("newer", OTHER_VERSION, Set.of());

        assertEquals(new VersionNotLiveReason("0.9.0"), reasonFor(row().version("0.9.0")));
    }

    @Test
    void theAnsweringInstanceIsLiveEvenBeforeItsFirstCheckIn() {
        assertTrue(liveDaemons.isEmpty());

        assertReason(WAITING_FOR_DISPATCH, row());
    }

    @Test
    void missingTaintsAreNamedForEveryInstanceOfTheRowsVersion() {
        liveDaemon("other", VERSION, Set.of("gpu", "eu"));
        // Has them all, but could never take the row.
        liveDaemon("newer", OTHER_VERSION, Set.of("gpu", "eu", "big", "ssd"));

        assertEquals(
                taintsMissing(
                        Map.of("other", List.of("big", "ssd"), SELF, List.of("big", "eu", "ssd"))),
                reasonFor(row().taints("gpu", "eu", "ssd", "big")));
    }

    @Test
    void aTaintSplitAcrossInstancesIsStillMissing() {
        liveDaemon("eu", VERSION, Set.of("eu"));

        // self has only gpu, the other only eu: neither can take a row that needs both.
        assertEquals(
                taintsMissing(Map.of("eu", List.of("gpu"), SELF, List.of("eu"))),
                reasonFor(row().taints("gpu", "eu")));
    }

    @Test
    void taintsAreNotMissingWhenAnyInstanceOfTheRowsVersionHasThemAll() {
        liveDaemon("eu", VERSION, Set.of("eu"));

        assertReason(WAITING_FOR_DISPATCH, row().taints("eu"));
    }

    @Test
    void missingTaintsAreKnownForAnotherVersionToo() {
        liveDaemon("newer", OTHER_VERSION, Set.of("eu"));

        assertEquals(
                taintsMissing(Map.of("newer", List.of("gpu"))),
                reasonFor(row().version(OTHER_VERSION).taints("gpu")));
    }

    @Test
    void aDisabledJobIsTheReasonOnEveryVersion() {
        when(jobService.isEnabled(JOB.canonicalClassName())).thenReturn(false);
        liveDaemon("newer", OTHER_VERSION, Set.of());

        assertReason(JOB_DISABLED, row());
        assertReason(JOB_DISABLED, row().version(OTHER_VERSION));
    }

    @Test
    void aJobThisVersionDoesNotKnowIsTheReasonForARowOfThisVersion() {
        when(jobService.findJobById(JOB.id())).thenReturn(Optional.empty());

        assertReason(JOB_UNKNOWN, row());
    }

    @Test
    void whatElseKeepsARowOfAnotherVersionWaitingIsLeftOpen() {
        // Whether that version knows the job, allows parallel runs or has a free thread for it
        // depends on that build; this one's answers would be guesses.
        liveDaemon("newer", OTHER_VERSION, Set.of());
        runUnderWay(10, JOB, JobRunState.BUSY);

        assertReason(UNDETERMINED, row().version(OTHER_VERSION));

        when(jobService.findJobById(JOB.id())).thenReturn(Optional.empty());
        assertReason(UNDETERMINED, row().version(OTHER_VERSION));
    }

    @Test
    void aDedicatedRunWaitsForDispatchWhereThisInstanceHasADedicatedRunner() {
        stubProperties(RUNNER.createProperty(JobRunnerKey.DEDICATED_K8S_JOB));
        when(jobService.hasRunner(JobRunnerKey.DEDICATED_K8S_JOB)).thenReturn(true);
        // Needs no thread of the runner group.
        when(currentJobRunner.hasCapacity(any())).thenReturn(false);

        assertReason(WAITING_FOR_DISPATCH, row());
    }

    @Test
    void aDedicatedRunHasNoRunnerWhenTheOnlySuitableInstanceLacksOne() {
        stubProperties(RUNNER.createProperty(JobRunnerKey.DEDICATED_K8S_JOB));
        liveDaemon("unsuitable", VERSION, Set.of());

        assertReason(NO_DEDICATED_RUNNER, row().taints("gpu"));
    }

    @Test
    void whetherAnotherInstanceHasADedicatedRunnerIsLeftOpen() {
        stubProperties(RUNNER.createProperty(JobRunnerKey.DEDICATED_K8S_JOB));
        liveDaemon("other", VERSION, Set.of("eu"));

        // Both could take it, this one has no dedicated runner.
        assertReason(UNDETERMINED, row());

        // Only the other one could take it, whatever this one has.
        when(jobService.hasRunner(JobRunnerKey.DEDICATED_K8S_JOB)).thenReturn(true);
        assertReason(UNDETERMINED, row().taints("eu"));
    }

    @Test
    void theOldestOtherRunUnderWayOfTheJobIsNamed() {
        runUnderWay(12, JOB, JobRunState.BUSY);
        runUnderWay(11, JOB, JobRunState.SCHEDULED);
        runUnderWay(10, OTHER_JOB, JobRunState.BUSY);

        assertEquals(new OtherRunUnderWayReason(11), reasonFor(row()));
    }

    @Test
    void aRunOfAnotherJobIsNotInTheWay() {
        runUnderWay(10, OTHER_JOB, JobRunState.BUSY);

        assertReason(WAITING_FOR_DISPATCH, row());
    }

    @Test
    void anotherRunIsNotInTheWayOfARowMarkedToRunInParallel() {
        runUnderWay(10, JOB, JobRunState.BUSY);

        assertReason(WAITING_FOR_DISPATCH, row().allowParallelRun());
    }

    @Test
    void aContinuationOnlyWaitsForTheLatestRun() {
        final var continued = runUnderWay(10, JOB, JobRunState.SCHEDULED);
        final var later = runUnderWay(11, JOB, JobRunState.BUSY);

        when(jobService.getLastJobRun(JOB.id())).thenReturn(Optional.of(later));
        assertEquals(new OtherRunUnderWayReason(11), reasonFor(row().continuing(10)));

        when(jobService.getLastJobRun(JOB.id())).thenReturn(Optional.of(continued));
        assertEquals(
                new SimpleReason(WAITING_FOR_DISPATCH),
                newService().reasonFor(row().continuing(10).build()).orElseThrow());
    }

    @Test
    void aContinuationIsJudgedByItsRunsRunnerNotTheJobsRunnerProperty() {
        runsUnderWay.add(jobRun(10, JOB, JobRunState.SCHEDULED, JobRunnerKey.DEDICATED_K8S_JOB));

        assertReason(NO_DEDICATED_RUNNER, row().continuing(10));
    }

    @Test
    void aContinuationWhoseRunIsNoLongerUnderWayIsLeftOpen() {
        assertReason(UNDETERMINED, row().continuing(10));
    }

    @Test
    void theReasonIsAnotherRunExactlyWhenTheDispatcherWouldRefuseTheRowForIt() {
        // The rule itself is shared; this guards how each side finds the runs under way.
        final var executor = new JobExecutorService(jobService, identity, List.of());
        when(jobService.getJobClassOrThrow(JOB)).thenAnswer(_ -> TestJob.class);
        when(jobService.instantiateJob(TestJob.class)).thenReturn(new TestJob());
        when(jobService.findJobId(TestJob.class)).thenReturn(Optional.of(JOB.id()));
        final var continued = jobRun(10, JOB, JobRunState.SCHEDULED, JobRunnerKey.CURRENT);
        final var otherBusy = jobRun(11, JOB, JobRunState.BUSY, JobRunnerKey.CURRENT);
        final var otherDone = jobRun(11, JOB, JobRunState.DONE, JobRunnerKey.CURRENT);

        var refused = 0;
        var checked = 0;
        for (final var parallelRuns : List.of(true, false)) {
            for (final var forceOverrides : List.of(true, false)) {
                stubProperties(
                        ALLOW_PARALLEL_RUNS.createProperty(parallelRuns),
                        FORCE_RUN_OVERRIDES_ALLOW_PARALLEL_RUNS.createProperty(forceOverrides));
                // By start, the latest last.
                for (final var runs :
                        List.of(
                                List.of(continued),
                                List.of(continued, otherBusy),
                                List.of(otherBusy, continued),
                                List.of(continued, otherDone))) {
                    runsUnderWay.clear();
                    runs.stream()
                            .filter(r -> r.latestState().isRunning())
                            .forEach(runsUnderWay::add);
                    when(jobService.getLastJobRun(JOB.id()))
                            .thenReturn(Optional.of(runs.getLast()));
                    when(jobService.hasRunningJobRun(JOB.id())).thenReturn(!runsUnderWay.isEmpty());
                    for (final var row :
                            Stream.of(false, true)
                                    .flatMap(force ->
                                            Stream.of(
                                                    row().forceRun(force),
                                                    row().forceRun(force).allowParallelRun(),
                                                    row().forceRun(force).continuing(10)))
                                    .map(RowBuilder::build)
                                    .toList()) {
                        final var code = newService().reasonFor(row).orElseThrow().code();
                        final var canStart = executor.canStart(row);
                        assertEquals(!canStart, code == OTHER_RUN_UNDER_WAY, row + " with " + runs);
                        refused += canStart ? 0 : 1;
                        checked++;
                    }
                }
            }
        }
        assertEquals(96, checked);
        assertTrue(refused > 0 && refused < checked, "must cover both outcomes");
    }

    @Test
    void theRunnerGroupIsFullOnlyWhenItIsOnEverySuitableInstance() {
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(false);
        assertReasonNow(RUNNER_GROUP_FULL, row());

        // One thread of two is taken there, by a run of another job in the same group.
        liveDaemon("other", VERSION, Set.of());
        busyOn("other", 20, OTHER_JOB);
        assertReasonNow(WAITING_FOR_DISPATCH, row());

        busyOn("other", 21, OTHER_JOB);
        assertReasonNow(RUNNER_GROUP_FULL, row());

        // A free thread here doesn't help a row only the other instance has the taints for.
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(true);
        assertReasonNow(WAITING_FOR_DISPATCH, row());
        liveDaemon("eu", VERSION, Set.of("eu"));
        busyOn("eu", 22, OTHER_JOB);
        busyOn("eu", 23, OTHER_JOB);
        assertReasonNow(RUNNER_GROUP_FULL, row().taints("eu"));
    }

    @Test
    void theRunsOccupyingAFullGroupAreNamedForTheSuitableInstancesOnly() {
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(false);
        when(currentJobRunner.getQueuedJobRuns())
                .thenReturn(Map.of(GROUP, List.of(new CurrentRunnerItem(TestJob.class, 31))));
        // A run is briefly in both while its thread picks it up.
        when(currentJobRunner.getActiveJobRuns())
                .thenReturn(
                        Map.of(
                                GROUP,
                                List.of(
                                        new CurrentRunnerItem(TestJob.class, 31),
                                        new CurrentRunnerItem(TestJob.class, 30)),
                                new RunnerGroup("queued-reason-unrelated", 1),
                                List.of(new CurrentRunnerItem(TestJob.class, 32))));
        liveDaemon("other", VERSION, Set.of("gpu"));
        busyOn("other", 21, OTHER_JOB);
        busyOn("other", 20, OTHER_JOB);
        liveDaemon("untainted", VERSION, Set.of());
        busyOn("untainted", 22, OTHER_JOB);
        busyOn("untainted", 23, OTHER_JOB);

        assertEquals(
                new RunnerGroupFullReason("queued-reason", List.of(20, 21, 30, 31)),
                reasonFor(row().taints("gpu")));
    }

    @Test
    void aFreeThreadOnAnInstanceOfAnotherVersionDoesNotCount() {
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(false);
        liveDaemon("newer", OTHER_VERSION, Set.of("gpu"));

        assertReason(RUNNER_GROUP_FULL, row());
    }

    @Test
    void onlyRunsHoldingAThreadInTheSameGroupCountOnAnotherInstance() {
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(false);
        liveDaemon("other", VERSION, Set.of());
        busyOn("other", 20, OTHER_JOB);

        // Waiting for something outside, e.g. a BaseStateJob: its thread is free again.
        runningOn("other", jobRun(21, OTHER_JOB, JobRunState.SCHEDULED, JobRunnerKey.CURRENT));
        // In a pod of its own.
        runningOn("other", jobRun(22, OTHER_JOB, JobRunState.BUSY, JobRunnerKey.DEDICATED_K8S_JOB));
        // Over, but its row is not reconciled yet.
        runningRows.add(row().runningOn("other", 23).build());
        // On another instance.
        busyOn("third", 24, OTHER_JOB);
        // From before "other" restarted under the same name.
        runsUnderWay.add(jobRun(25, OTHER_JOB, JobRunState.BUSY, JobRunnerKey.CURRENT));
        runningRows.add(
                row().runningOn("other", 25).updatedAt(STARTED_AT.minusSeconds(60)).build());
        // In another group.
        final var elsewhere = new JobClassAndId(3, "ch.uetlib.job.ElsewhereJob");
        when(jobService.findJobById(3)).thenReturn(Optional.of(elsewhere));
        when(jobService.getProperties(elsewhere))
                .thenReturn(
                        properties(
                                RUNNER_GROUP.createProperty(
                                        new RunnerGroup("queued-reason-elsewhere", 2))));
        busyOn("other", 26, elsewhere);
        assertReason(WAITING_FOR_DISPATCH, row());

        busyOn("other", 27, OTHER_JOB);
        assertReasonNow(RUNNER_GROUP_FULL, row());
    }

    @Test
    void manyRowsShareOneLoadAndNothingIsWritten() {
        liveDaemon("other", VERSION, Set.of());
        when(currentJobRunner.hasCapacity(GROUP)).thenReturn(false);
        busyOn("other", 20, OTHER_JOB);
        busyOn("other", 21, OTHER_JOB);
        runUnderWay(10, JOB, JobRunState.SCHEDULED);
        final var later = runUnderWay(11, JOB, JobRunState.BUSY);
        when(jobService.getLastJobRun(JOB.id())).thenReturn(Optional.of(later));

        IntStream.range(0, 50)
                .forEach(_ -> {
                    assertReason(OTHER_RUN_UNDER_WAY, row());
                    assertReason(OTHER_RUN_UNDER_WAY, row().continuing(10));
                    assertReason(RUNNER_GROUP_FULL, row().allowParallelRun());
                });

        verify(daemons).liveDaemons();
        verify(jobDataService).findQueuedRunsByState(JobRunQueueState.RUNNING);
        verify(jobDataService).findJobRunByStates(JobRunState.RUNNING_STATES);
        verifyNoMoreInteractions(daemons, jobDataService);
        verify(jobService).getProperties(JOB);
        verify(jobService).getProperties(OTHER_JOB);
        verify(jobService).getLastJobRun(JOB.id());
        verify(jobService, atLeastOnce()).versionTag();
        verify(jobService, atLeastOnce()).findJobById(anyInt());
        verify(jobService, atLeastOnce()).isEnabled(any());
        verifyNoMoreInteractions(jobService);
    }

    @Test
    void aJobThatCannotBeInstantiatedHereDoesNotBreakTheQueue() {
        when(jobService.getProperties(JOB)).thenThrow(new IllegalStateException("no such bean"));

        assertReason(UNDETERMINED, row());
    }

    private void assertReason(final JobQueuedReasonCode expected, final RowBuilder row) {
        assertEquals(expected, reasonFor(row).code());
    }

    /** {@link #assertReason} past what the service has cached. */
    private void assertReasonNow(final JobQueuedReasonCode expected, final RowBuilder row) {
        assertEquals(expected, newService().reasonFor(row.build()).orElseThrow().code());
    }

    private JobQueuedReason reasonFor(final RowBuilder row) {
        return service.reasonFor(row.build()).orElseThrow();
    }

    private static JobQueuedReason taintsMissing(final Map<String, List<String>> byInstance) {
        return new TaintsMissingReason(new TreeMap<>(byInstance));
    }

    private JobQueuedReasonService newService() {
        return new JobQueuedReasonService(
                jobService, jobDataService, daemons, currentJobRunner, identity);
    }

    private void stubProperties(final JobProperty<?>... values) {
        final var properties = properties(values);
        when(jobService.getProperties(any(JobClassAndId.class))).thenReturn(properties);
        when(jobService.getProperties(any(TestJob.class))).thenReturn(properties);
    }

    @SuppressWarnings("unchecked")
    private static JobProperties properties(final JobProperty<?>... values) {
        return new JobProperties(
                Stream.of(values).map(value -> (JobProperty<Object>) value).toList());
    }

    private void liveDaemon(final String name, final String version, final Set<String> taints) {
        liveDaemons.add(
                new JobDaemon(
                        1,
                        name,
                        version,
                        taints,
                        true,
                        null,
                        false,
                        null,
                        STARTED_AT,
                        Instant.now()));
    }

    private JobRun runUnderWay(final int id, final JobClassAndId job, final JobRunState state) {
        final var run = jobRun(id, job, state, JobRunnerKey.CURRENT);
        runsUnderWay.add(run);
        return run;
    }

    private void busyOn(final String instance, final int runId, final JobClassAndId job) {
        runningOn(instance, jobRun(runId, job, JobRunState.BUSY, JobRunnerKey.CURRENT));
    }

    private void runningOn(final String instance, final JobRun run) {
        runsUnderWay.add(run);
        runningRows.add(row().runningOn(instance, run.id()).build());
    }

    private static JobRun jobRun(
            final int id,
            final JobClassAndId job,
            final JobRunState state,
            final JobRunnerKey runnerKey) {
        return new JobRun(id, job.id(), VERSION, Instant.now(), null, state, runnerKey, null, null);
    }

    private static RowBuilder row() {
        return new RowBuilder();
    }

    /** A fresh, still {@code QUEUED} row of {@link #JOB}, unless told otherwise. */
    private static final class RowBuilder {
        private JobRunQueueState state = JobRunQueueState.QUEUED;
        private String version = VERSION;
        private Set<JobRunnerTaint> taints = Set.of();
        private @Nullable Integer jobRunId;
        private @Nullable String runner;
        private Instant updatedAt = Instant.now();
        private boolean forceRun;
        private boolean allowParallelRun;

        RowBuilder state(final JobRunQueueState state) {
            this.state = state;
            return this;
        }

        RowBuilder version(final String version) {
            this.version = version;
            return this;
        }

        RowBuilder taints(final String... taints) {
            this.taints = Set.copyOf(Stream.of(taints).map(JobRunnerTaint::from).toList());
            return this;
        }

        RowBuilder continuing(final int jobRunId) {
            this.jobRunId = jobRunId;
            return this;
        }

        RowBuilder runningOn(final String runner, final int jobRunId) {
            this.state = JobRunQueueState.RUNNING;
            this.runner = runner;
            this.jobRunId = jobRunId;
            return this;
        }

        RowBuilder updatedAt(final Instant updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        RowBuilder forceRun(final boolean forceRun) {
            this.forceRun = forceRun;
            return this;
        }

        RowBuilder allowParallelRun() {
            this.allowParallelRun = true;
            return this;
        }

        JobQueuedRun build() {
            return new JobQueuedRun(
                    1,
                    null,
                    JOB.id(),
                    version,
                    state,
                    jobRunId,
                    runner,
                    updatedAt,
                    updatedAt,
                    taints,
                    new JobRunArguments(forceRun),
                    allowParallelRun);
        }
    }
}
