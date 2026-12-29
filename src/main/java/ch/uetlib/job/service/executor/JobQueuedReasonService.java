package ch.uetlib.job.service.executor;

import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.JOB_DISABLED;
import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.JOB_UNKNOWN;
import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.NO_DEDICATED_RUNNER;
import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.UNDETERMINED;
import static ch.uetlib.job.model.client.queue.JobQueuedReasonCode.WAITING_FOR_DISPATCH;
import static ch.uetlib.job.service.executor.JobRunQueueService.missingTaints;

import ch.uetlib.core.utils.MapCollectors;
import ch.uetlib.core.utils.SingleCache;
import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobQueuedRun;
import ch.uetlib.job.model.JobRun;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.client.queue.JobQueuedReason;
import ch.uetlib.job.model.client.queue.OtherRunUnderWayReason;
import ch.uetlib.job.model.client.queue.RunnerGroupFullReason;
import ch.uetlib.job.model.client.queue.SimpleReason;
import ch.uetlib.job.model.client.queue.TaintsMissingReason;
import ch.uetlib.job.model.client.queue.VersionNotLiveReason;
import ch.uetlib.job.model.properties.JobProperties;
import ch.uetlib.job.model.properties.JobPropertyDefinitions;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.model.queue.JobRunQueueState;
import ch.uetlib.job.model.runner.RunnerGroup;
import ch.uetlib.job.service.JobService;
import ch.uetlib.job.service.executor.runners.CurrentJobRunner;
import ch.uetlib.job.service.executor.runners.CurrentRunnerItem;
import ch.uetlib.job.service.instance.JobDaemonRegistrationService;
import ch.uetlib.job.service.instance.JobInstanceIdentity;

import com.github.benmanes.caffeine.cache.Caffeine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Tells why a row is still {@code QUEUED}: why no live instance takes it, not just this one
 * (SCHEDULING.md §2). Read-only, on data at most {@link #SNAPSHOT_MAX_AGE} old.
 */
@Service
@Profile("!job-run")
public class JobQueuedReasonService {

    private static final Logger logger = LoggerFactory.getLogger(JobQueuedReasonService.class);

    private static final Duration SNAPSHOT_MAX_AGE = Duration.ofSeconds(5);

    private final JobService jobService;
    private final JobDataService jobDataService;
    private final JobDaemonRegistrationService jobDaemonRegistrationService;
    private final CurrentJobRunner currentJobRunner;
    private final Instance self;

    private final SingleCache<Snapshot> snapshotCache =
            new SingleCache<>(Caffeine.newBuilder().expireAfterWrite(SNAPSHOT_MAX_AGE).build());

    public JobQueuedReasonService(
            final JobService jobService,
            final JobDataService jobDataService,
            final JobDaemonRegistrationService jobDaemonRegistrationService,
            final CurrentJobRunner currentJobRunner,
            final JobInstanceIdentity identity) {
        this.jobService = jobService;
        this.jobDataService = jobDataService;
        this.jobDaemonRegistrationService = jobDaemonRegistrationService;
        this.currentJobRunner = currentJobRunner;
        this.self =
                new Instance(
                        identity.name(),
                        jobService.versionTag(),
                        identity.taints(),
                        identity.startedAt());
    }

    /** Empty for a row that isn't {@code QUEUED}. */
    public Optional<JobQueuedReason> reasonFor(final JobQueuedRun row) {
        if (row.queueState() != JobRunQueueState.QUEUED) {
            return Optional.empty();
        }
        try {
            return Optional.of(determine(row, snapshotCache.get(this::loadSnapshot)));
        } catch (final RuntimeException e) {
            // E.g. a job that can't be instantiated here; the queue must stay readable.
            logger.debug("Could not determine why {} is still queued.", row, e);
            return Optional.of(new SimpleReason(UNDETERMINED));
        }
    }

    private JobQueuedReason determine(final JobQueuedRun row, final Snapshot snapshot) {
        final var ofVersion =
                snapshot.instances().stream()
                        .filter(instance -> instance.version().equals(row.versionTag()))
                        .toList();
        if (ofVersion.isEmpty()) {
            return new VersionNotLiveReason(row.versionTag());
        }
        final var suitable =
                ofVersion.stream()
                        .filter(instance -> missingTaints(row, instance.taints()).isEmpty())
                        .toList();
        if (suitable.isEmpty()) {
            return new TaintsMissingReason(missingTaintsByInstance(row, ofVersion));
        }
        final var job = jobService.findJobById(row.jobId());
        if (job.isPresent() && !jobService.isEnabled(job.get().canonicalClassName())) {
            return new SimpleReason(JOB_DISABLED);
        }
        if (!row.versionTag().equals(self.version())) {
            // Its jobs and their properties may differ from this build's.
            return new SimpleReason(UNDETERMINED);
        }
        return job.map(known -> determineForOwnVersion(row, known, suitable, snapshot))
                .orElseGet(() -> new SimpleReason(JOB_UNKNOWN));
    }

    /**
     * @param suitable the instances with the row's version and taints
     */
    private JobQueuedReason determineForOwnVersion(
            final JobQueuedRun row,
            final JobClassAndId job,
            final List<Instance> suitable,
            final Snapshot snapshot) {
        final var continuedRun =
                Optional.ofNullable(row.jobRunId()).map(snapshot.runsUnderWay()::get);
        if (row.jobRunId() != null && continuedRun.isEmpty()) {
            // The run it continues has ended, or is newer than the snapshot.
            return new SimpleReason(UNDETERMINED);
        }
        final var properties = properties(job, snapshot);
        final var isDedicated =
                continuedRun
                                .map(JobRun::runnerKey)
                                .orElseGet(() ->
                                        properties
                                                .get(JobPropertyDefinitions.RUNNER)
                                                .valueNonNull())
                        == JobRunnerKey.DEDICATED_K8S_JOB;
        final var canRunHere =
                suitable.contains(self)
                        && (!isDedicated || jobService.hasRunner(JobRunnerKey.DEDICATED_K8S_JOB));
        if (isDedicated && !canRunHere && suitable.equals(List.of(self))) {
            return new SimpleReason(NO_DEDICATED_RUNNER);
        }
        final var runInTheWay = findRunInTheWay(row, properties, snapshot);
        if (runInTheWay.isPresent()) {
            return new OtherRunUnderWayReason(runInTheWay.get().id());
        }
        if (isDedicated) {
            // Whether another instance has a dedicated runner is only known there.
            return new SimpleReason(canRunHere ? WAITING_FOR_DISPATCH : UNDETERMINED);
        }
        final var runnerGroup = properties.get(JobPropertyDefinitions.RUNNER_GROUP).valueNonNull();
        if (suitable.stream().noneMatch(i -> hasCapacity(i, runnerGroup, snapshot))) {
            return new RunnerGroupFullReason(
                    runnerGroup.identifier(),
                    suitable.stream()
                            .flatMap(i -> occupyingRunIds(i, runnerGroup, snapshot).stream())
                            .distinct()
                            .sorted()
                            .toList());
        }
        return new SimpleReason(WAITING_FOR_DISPATCH);
    }

    private static SortedMap<String, List<String>> missingTaintsByInstance(
            final JobQueuedRun row, final Collection<Instance> instances) {
        final var byInstance = new TreeMap<String, List<String>>();
        for (final var instance : instances) {
            byInstance.put(
                    instance.name(),
                    missingTaints(row, instance.taints()).stream().sorted().toList());
        }
        return byInstance;
    }

    /** The run {@link JobExecutorService#canStart} would refuse the row for. */
    private Optional<JobRun> findRunInTheWay(
            final JobQueuedRun row, final JobProperties properties, final Snapshot snapshot) {
        if (JobExecutorService.mayRunInParallel(
                properties, row.arguments(), row.jobRunId(), row.allowParallelRun())) {
            return Optional.empty();
        }
        final var oldestOther =
                snapshot.runsUnderWay().values().stream()
                        .filter(run -> run.jobId() == row.jobId())
                        .filter(run -> !Objects.equals(run.id(), row.jobRunId()))
                        .min(Comparator.comparingInt(JobRun::id));
        if (row.jobRunId() == null || oldestOther.isEmpty()) {
            return oldestOther;
        }
        // A continuation only waits for the job's latest run.
        return snapshot.lastRunByJobId()
                .computeIfAbsent(row.jobId(), jobService::getLastJobRun)
                .filter(run -> run.latestState().isRunning())
                .filter(run -> !Objects.equals(run.id(), row.jobRunId()));
    }

    /** {@link CurrentJobRunner#hasCapacity} on {@code instance}. */
    private boolean hasCapacity(
            final Instance instance, final RunnerGroup runnerGroup, final Snapshot snapshot) {
        return instance.equals(self)
                ? currentJobRunner.hasCapacity(runnerGroup)
                : occupyingRunIds(instance, runnerGroup, snapshot).size()
                        < runnerGroup.threadPoolSize();
    }

    /**
     * The runs holding a thread of {@code runnerGroup} on {@code instance}. For another instance,
     * read from its queue rows: a {@code BUSY} run holds a thread there, a {@code SCHEDULED} one
     * doesn't.
     */
    private List<Integer> occupyingRunIds(
            final Instance instance, final RunnerGroup runnerGroup, final Snapshot snapshot) {
        if (instance.equals(self)) {
            return Stream.of(
                            currentJobRunner.getQueuedJobRuns(),
                            currentJobRunner.getActiveJobRuns())
                    .flatMap(runs -> runs.getOrDefault(runnerGroup, List.of()).stream())
                    .map(CurrentRunnerItem::jobRunId)
                    .toList();
        }
        return snapshot.runningRows().stream()
                .filter(row -> instance.name().equals(row.runner()))
                // Older rows are left over from before a restart under the same name.
                .filter(row -> !row.updatedAt().isBefore(instance.startedAt()))
                .map(JobQueuedRun::jobRunId)
                .filter(Objects::nonNull)
                .map(snapshot.runsUnderWay()::get)
                .filter(Objects::nonNull)
                .filter(run -> run.latestState() == JobRunState.BUSY)
                .filter(run -> run.runnerKey() == JobRunnerKey.CURRENT)
                .filter(run -> isInGroup(run, runnerGroup, snapshot))
                .map(JobRun::id)
                .toList();
    }

    private boolean isInGroup(
            final JobRun run, final RunnerGroup runnerGroup, final Snapshot snapshot) {
        return jobService
                .findJobById(run.jobId())
                .map(job -> properties(job, snapshot).get(JobPropertyDefinitions.RUNNER_GROUP))
                .filter(property -> runnerGroup.equals(property.valueNonNull()))
                .isPresent();
    }

    private JobProperties properties(final JobClassAndId job, final Snapshot snapshot) {
        return snapshot.propertiesByJobId()
                .computeIfAbsent(job.id(), _ -> jobService.getProperties(job));
    }

    private Snapshot loadSnapshot() {
        final var others =
                jobDaemonRegistrationService.liveDaemons().stream()
                        .filter(daemon -> !daemon.daemonName().equals(self.name()))
                        .map(daemon ->
                                new Instance(
                                        daemon.daemonName(),
                                        daemon.version(),
                                        daemon.taints(),
                                        daemon.startedAt()));
        return new Snapshot(
                Stream.concat(Stream.of(self), others).toList(),
                jobDataService.findQueuedRunsByState(JobRunQueueState.RUNNING),
                jobDataService.findJobRunByStates(JobRunState.RUNNING_STATES).stream()
                        .collect(MapCollectors.toMap(JobRun::id)),
                new ConcurrentHashMap<>(),
                new ConcurrentHashMap<>());
    }

    private record Instance(String name, String version, Set<String> taints, Instant startedAt) {}

    /** What all rows are judged by; the two maps fill up per job as rows ask for them. */
    private record Snapshot(
            List<Instance> instances,
            List<JobQueuedRun> runningRows,
            Map<Integer, JobRun> runsUnderWay,
            Map<Integer, JobProperties> propertiesByJobId,
            Map<Integer, Optional<JobRun>> lastRunByJobId) {}
}
