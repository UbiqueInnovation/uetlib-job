package ch.uetlib.job.service.triggers;

import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.triggers.FixedRateTrigger;
import ch.uetlib.job.model.triggers.TriggerType;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;

@Service
@Profile("!job-run")
public class FixedRateTriggerService implements TriggerService<FixedRateTrigger> {

    private static final Logger logger = LoggerFactory.getLogger(FixedRateTriggerService.class);

    private final TaskScheduler taskScheduler;
    private final JobDataService jobDataService;

    private final Map<Integer, Registration> registrations = new HashMap<>();
    private final Map<Integer, ScheduledFuture<?>> scheduledJobs = new HashMap<>();
    private boolean primary;

    public FixedRateTriggerService(
            final TaskScheduler taskScheduler, final JobDataService jobDataService) {
        this.taskScheduler = taskScheduler;
        this.jobDataService = jobDataService;
    }

    @Override
    public synchronized void addTrigger(
            final int triggerId,
            final FixedRateTrigger triggerDefinition,
            final JobClassAndId job,
            final Consumer<JobRunArguments> jobRunner) {
        removeTrigger(triggerId);
        final var delay =
                Objects.requireNonNullElse(triggerDefinition.initialDelay(), Duration.ZERO);
        final Runnable fire =
                () ->
                        jobRunner.accept(
                                new JobRunArguments(
                                        false, TriggerType.FIXED_RATE, null, null, null));
        final var registration =
                new Registration(triggerDefinition, job, fire, Instant.now().plus(delay));
        registrations.put(triggerId, registration);
        if (primary) {
            schedule(triggerId, registration);
        }
    }

    @Override
    public synchronized void onPrimaryLease(final boolean holdsLease) {
        primary = holdsLease;
        if (holdsLease) {
            registrations.forEach((triggerId, registration) -> {
                if (!scheduledJobs.containsKey(triggerId)) {
                    schedule(triggerId, registration);
                }
            });
        } else {
            List.copyOf(scheduledJobs.keySet()).forEach(this::cancel);
        }
    }

    synchronized boolean isScheduled(final int triggerId) {
        return scheduledJobs.containsKey(triggerId);
    }

    static Instant firstFiring(
            final Instant now,
            final Instant earliestStart,
            final @Nullable Instant lastQueuedAt,
            final Duration period) {
        final var next =
                lastQueuedAt == null
                        ? now
                        : Collections.min(List.of(lastQueuedAt, now)).plus(period);
        return Collections.max(List.of(now, earliestStart, next));
    }

    private void schedule(final int triggerId, final Registration registration) {
        final var period = registration.definition().period();
        final Instant lastQueuedAt;
        try {
            lastQueuedAt =
                    jobDataService
                            .findLastQueuedAt(registration.job().id(), TriggerType.FIXED_RATE)
                            .orElse(null);
        } catch (final RuntimeException e) {
            logger.warn(
                    "Could not schedule {}, retrying at the next check-in.", registration.job(), e);
            return;
        }
        final var start =
                firstFiring(Instant.now(), registration.earliestStart(), lastQueuedAt, period);
        scheduledJobs.put(
                triggerId, taskScheduler.scheduleAtFixedRate(registration.fire(), start, period));
        logger.info("Scheduled {} every {} from {}.", registration.job(), period, start);
    }

    @Override
    public synchronized void removeTrigger(final int triggerId) {
        registrations.remove(triggerId);
        cancel(triggerId);
    }

    private void cancel(final int triggerId) {
        final var future = scheduledJobs.remove(triggerId);
        if (future != null) {
            future.cancel(false);
        }
    }

    private record Registration(
            FixedRateTrigger definition, JobClassAndId job, Runnable fire, Instant earliestStart) {}
}
