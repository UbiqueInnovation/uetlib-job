package ch.uetlib.job.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ch.uetlib.job.Job;
import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobDaemon;
import ch.uetlib.job.model.JobRunContext;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.triggers.FixedRateTrigger;
import ch.uetlib.job.model.triggers.JobTriggersConfig;
import ch.uetlib.job.model.triggers.Trigger;
import ch.uetlib.job.model.triggers.TriggerType;
import ch.uetlib.job.service.JobService;
import ch.uetlib.job.service.instance.JobDaemonRegistrationService;
import ch.uetlib.job.service.instance.JobInstanceIdentity;
import ch.uetlib.job.service.triggers.FixedRateTriggerService;
import ch.uetlib.job.service.triggers.TriggerCoordinatorService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The listener exists on every instance, so it checks the profiles and looks the services up only
 * when the application is ready.
 */
class ApplicationReadyListenerTest {

    private final TriggerCoordinatorService coordinator = mock(TriggerCoordinatorService.class);
    private final JobDaemonRegistrationService registration =
            mock(JobDaemonRegistrationService.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<TriggerCoordinatorService> coordinatorProvider =
            mock(ObjectProvider.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<JobDaemonRegistrationService> registrationProvider =
            mock(ObjectProvider.class);

    @Test
    void aCoordinatingInstanceTakesTheLeaseBetweenPreparingAndSchedulingTheTriggers() {
        when(coordinatorProvider.getIfAvailable()).thenReturn(coordinator);
        when(registrationProvider.getIfAvailable()).thenReturn(registration);

        ready(listener());

        // The lease is taken between preparing and scheduling the triggers.
        final var order = inOrder(coordinator, registration);
        order.verify(coordinator).prepareTriggers();
        order.verify(registration).checkIn();
        order.verify(coordinator).scheduleTriggers();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRolloutKeepsTheFixedRateRhythmOfThePreviousPrimary() {
        final var data = mock(JobDataService.class);
        final var jobs = mock(JobService.class);
        final var scheduler = mock(TaskScheduler.class);
        final var identity = new JobInstanceIdentity("pod-new", Set.of(), Instant.now());
        final var realCoordinator =
                new TriggerCoordinatorService(
                        data,
                        jobs,
                        identity,
                        List.of(new FixedRateTriggerService(scheduler, data)),
                        new MockEnvironment());
        final ObjectProvider<TriggerCoordinatorService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(realCoordinator);
        when(jobs.versionTag()).thenReturn("1.0.0");
        final var realRegistration =
                new JobDaemonRegistrationService(
                        data, jobs, identity, provider, Duration.ofSeconds(90), null);
        when(coordinatorProvider.getIfAvailable()).thenReturn(realCoordinator);
        when(registrationProvider.getIfAvailable()).thenReturn(realRegistration);
        final var trigger = new FixedRateTrigger(Duration.ofMinutes(10));
        doReturn(List.of(FixedRateJob.class)).when(jobs).getAllJobClasses();
        doReturn(new FixedRateJob(JobTriggersConfig.fixed(trigger)))
                .when(jobs)
                .instantiateJob(FixedRateJob.class);
        when(jobs.jobClassAndIdOrThrow(FixedRateJob.class))
                .thenReturn(new JobClassAndId(1, FixedRateJob.class));
        when(data.getAllDbTriggersByJobId())
                .thenReturn(Map.of(1, List.of(new Trigger(5, 1, trigger))));
        final var self =
                new JobDaemon(
                        2,
                        "pod-new",
                        "1.0.0",
                        Set.of(),
                        true,
                        1,
                        false,
                        null,
                        identity.startedAt(),
                        Instant.now());
        when(data.checkInDaemon(any(), any(), any(), anyBoolean(), any(), any())).thenReturn(self);
        when(data.findLiveDaemons(any())).thenReturn(List.of(self));
        when(data.takePrimaryLease(eq("pod-new"), any(), any())).thenReturn(true);
        final var lastQueuedAt = Instant.now().minus(Duration.ofMinutes(4));
        when(data.findLastQueuedAt(1, TriggerType.FIXED_RATE))
                .thenReturn(Optional.of(lastQueuedAt));

        ready(listener());

        verify(scheduler)
                .scheduleAtFixedRate(
                        any(), eq(lastQueuedAt.plus(trigger.period())), eq(trigger.period()));
    }

    @Test
    void aDedicatedJobRunPodLooksNothingUp() {
        // JobApplication starts --job pods with both profiles; neither service exists there.
        ready(listener("job-run", TriggerCoordinatorService.NO_PRIMARY_PROFILE));

        verifyNoInteractions(coordinatorProvider, registrationProvider);
    }

    @Test
    void anInstanceWithoutPrimaryLooksNothingUp() {
        ready(listener(TriggerCoordinatorService.NO_PRIMARY_PROFILE));

        verifyNoInteractions(coordinatorProvider, registrationProvider);
    }

    @Test
    void aCoordinatingInstanceWithoutTheDaemonRegistrationFailsBeforeItIsReady() {
        when(coordinatorProvider.getIfAvailable()).thenReturn(coordinator);
        when(registrationProvider.getIfAvailable()).thenReturn(null);

        final var listener = listener();
        final var failure = assertThrows(IllegalStateException.class, listener::resolveServices);

        assertTrue(failure.getMessage().contains("JobDaemonRegistrationService (present: false)"));
        verifyNoInteractions(coordinator);
    }

    @Test
    void aCoordinatingInstanceWithoutTheCoordinatorFailsBeforeItIsReady() {
        when(coordinatorProvider.getIfAvailable()).thenReturn(null);
        when(registrationProvider.getIfAvailable()).thenReturn(registration);

        final var listener = listener();
        final var failure = assertThrows(IllegalStateException.class, listener::resolveServices);

        assertTrue(failure.getMessage().contains("TriggerCoordinatorService (present: false)"));
    }

    /** What Spring does: {@code @PostConstruct} at creation, the listener once ready. */
    private static void ready(final ApplicationReadyListener listener) {
        listener.resolveServices();
        listener.onStartup();
    }

    private ApplicationReadyListener listener(final String... activeProfiles) {
        final var environment = new MockEnvironment();
        environment.setActiveProfiles(activeProfiles);
        return new ApplicationReadyListener(environment, coordinatorProvider, registrationProvider);
    }

    private record FixedRateJob(JobTriggersConfig triggersConfig) implements Job {
        @Override
        public JobRunState run(final JobRunContext jobRunContext) {
            throw new UnsupportedOperationException();
        }

        @Override
        public JobTriggersConfig triggersConfig() {
            return triggersConfig;
        }
    }
}
