package ch.uetlib.job.service.triggers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.triggers.FixedRateTrigger;
import ch.uetlib.job.model.triggers.TriggerType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

class FixedRateTriggerServiceTest {

    private static final int TRIGGER_ID = 7;
    private static final JobClassAndId JOB = new JobClassAndId(3, "ch.example.HealthCheckJob");
    private static final Duration PERIOD = Duration.ofMinutes(10);
    private static final Instant NOW = Instant.parse("2026-12-11T14:46:57Z");

    private final TaskScheduler taskScheduler = mock(TaskScheduler.class);
    private final JobDataService jobDataService = mock(JobDataService.class);
    private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
    private final List<JobRunArguments> fired = new ArrayList<>();
    private final FixedRateTriggerService service =
            new FixedRateTriggerService(taskScheduler, jobDataService);

    @BeforeEach
    void setUp() {
        doReturn(future).when(taskScheduler).scheduleAtFixedRate(any(), any(Instant.class), any());
    }

    @Test
    void firstFiring() {
        final var later = NOW.plus(Duration.ofMinutes(1));
        assertEquals(NOW, FixedRateTriggerService.firstFiring(NOW, NOW, null, PERIOD));
        assertEquals(later, FixedRateTriggerService.firstFiring(NOW, later, null, PERIOD));
        assertEquals(
                NOW,
                FixedRateTriggerService.firstFiring(
                        NOW, NOW, NOW.minus(PERIOD.multipliedBy(2)), PERIOD));
        assertEquals(
                later,
                FixedRateTriggerService.firstFiring(
                        NOW, later, NOW.minus(PERIOD.multipliedBy(2)), PERIOD));
        assertEquals(
                NOW.plus(Duration.ofMinutes(7)),
                FixedRateTriggerService.firstFiring(
                        NOW, NOW, NOW.minus(Duration.ofMinutes(3)), PERIOD));
        assertEquals(
                NOW.plus(PERIOD),
                FixedRateTriggerService.firstFiring(
                        NOW, NOW, NOW.plus(Duration.ofMinutes(3)), PERIOD));
    }

    @Test
    void schedulesOnlyWhilePrimaryFromTheLastFixedRateQueueing() {
        final var lastQueuedAt = Instant.now().minus(Duration.ofMinutes(3));
        lastQueued(lastQueuedAt);
        register(PERIOD);

        service.onPrimaryLease(false);
        assertFalse(service.isScheduled(TRIGGER_ID));
        verifyNoInteractions(jobDataService);

        service.onPrimaryLease(true);
        service.onPrimaryLease(true);
        assertEquals(lastQueuedAt.plus(PERIOD), scheduledStart());
        firedRunnable().run();
        assertEquals(TriggerType.FIXED_RATE, fired.getFirst().triggerType());
    }

    @Test
    void losingTheLeaseCancelsAndRetakingItReschedulesFromTheLatestQueueing() {
        register(PERIOD);
        service.onPrimaryLease(true);
        service.onPrimaryLease(false);
        verify(future).cancel(false);
        assertFalse(service.isScheduled(TRIGGER_ID));

        final var otherInstancesRun = Instant.now().minus(Duration.ofMinutes(2));
        lastQueued(otherInstancesRun);
        clearInvocations(taskScheduler);
        service.onPrimaryLease(true);
        assertEquals(otherInstancesRun.plus(PERIOD), scheduledStart());
    }

    @Test
    void aTriggerAddedWhilePrimaryIsScheduledAndReplacedOnReAdd() {
        service.onPrimaryLease(true);
        register(PERIOD);
        assertTrue(service.isScheduled(TRIGGER_ID));

        register(PERIOD.multipliedBy(2));
        verify(future).cancel(false);
        verify(taskScheduler)
                .scheduleAtFixedRate(any(), any(Instant.class), eq(PERIOD.multipliedBy(2)));

        service.removeTrigger(TRIGGER_ID);
        assertFalse(service.isScheduled(TRIGGER_ID));
    }

    @Test
    void aFailedLookupIsRetriedAtTheNextCheckIn() {
        register(PERIOD);
        when(jobDataService.findLastQueuedAt(anyInt(), any()))
                .thenThrow(new IllegalStateException());
        assertDoesNotThrow(() -> service.onPrimaryLease(true));
        assertFalse(service.isScheduled(TRIGGER_ID));

        lastQueued(Instant.now());
        service.onPrimaryLease(true);
        assertTrue(service.isScheduled(TRIGGER_ID));
    }

    private void register(final Duration period) {
        service.onStartup(TRIGGER_ID, new FixedRateTrigger(period), JOB, fired::add);
    }

    private void lastQueued(final Instant lastQueuedAt) {
        doReturn(Optional.of(lastQueuedAt))
                .when(jobDataService)
                .findLastQueuedAt(JOB.id(), TriggerType.FIXED_RATE);
    }

    private Instant scheduledStart() {
        final var start = ArgumentCaptor.forClass(Instant.class);
        verify(taskScheduler).scheduleAtFixedRate(any(), start.capture(), eq(PERIOD));
        return start.getValue();
    }

    private Runnable firedRunnable() {
        final var runnable = ArgumentCaptor.forClass(Runnable.class);
        verify(taskScheduler).scheduleAtFixedRate(runnable.capture(), any(Instant.class), any());
        return runnable.getValue();
    }
}
