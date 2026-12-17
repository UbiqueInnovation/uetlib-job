package ch.uetlib.job.data.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ch.uetlib.core.exception.ResourceNotFoundException;
import ch.uetlib.job.data.repository.*;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.entity.JobPropertyEntity;
import ch.uetlib.job.model.entity.JobQueuedRunEntity;
import ch.uetlib.job.model.entity.JobRunEntity;
import ch.uetlib.job.model.entity.JobRunStateTransitionEntity;
import ch.uetlib.job.model.properties.JobPropertyDefinitions;
import ch.uetlib.job.model.properties.enums.JobQueueBehavior;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.model.triggers.TriggerType;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** Mock-based coverage of the {@link JobDataService} branches the database tests don't reach. */
class JobDataServiceTest {

    private final JobRunRepository jobRunRepository = mock(JobRunRepository.class);
    private final JobRunStateTransitionRepository jobRunStateTransitionRepository =
            mock(JobRunStateTransitionRepository.class);
    private final JobPropertyRepository jobPropertyRepository = mock(JobPropertyRepository.class);
    private final JobDataService jobDataService =
            jobDataService(mock(JobQueuedRunRepository.class), JsonMapper.shared());

    private JobDataService jobDataService(
            final JobQueuedRunRepository jobQueuedRunRepository, final JsonMapper jsonMapper) {
        return new JobDataService(
                mock(JobRepository.class),
                mock(JobTriggerRepository.class),
                jobPropertyRepository,
                jobRunRepository,
                jobRunStateTransitionRepository,
                mock(JobRunInputRepository.class),
                mock(JobRunDatabaseSubmissionRepository.class),
                jobQueuedRunRepository,
                mock(JobDaemonRepository.class),
                mock(K8sJobRepository.class),
                mock(LoggingEventRepository.class),
                mock(JdbcTemplate.class),
                jsonMapper,
                Duration.ofSeconds(90));
    }

    private static final int JOB_RUN_ID = 42;

    @BeforeEach
    void stubSaveToEchoInput() {
        when(jobRunRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void throwsResourceNotFoundWhenTheJobRunDoesNotExist() {
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.empty());

        final var now = Instant.now();
        assertThrows(
                ResourceNotFoundException.class,
                () -> jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.DONE, now));
    }

    @Test
    void runningStateWithAStaleFinishedAtClearsItBeforeTheTransition() {
        final var entity = jobRunEntity(JobRunState.BUSY, Instant.now().minusSeconds(60));
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        stubNoRaceTransition();

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.BUSY, Instant.now());

        // First save clears the stale finishedAt, second is the transition's own save.
        verify(jobRunRepository, times(2)).save(entity);
        assertNull(entity.finishedAt());
    }

    @Test
    void acknowledgingAnAcknowledgeableRunRecordsAnExtraTransitionBeforeFinishing() {
        final var entity = jobRunEntity(JobRunState.ERROR, null);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        stubNoRaceTransition();

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.ACKNOWLEDGED, Instant.now());

        // One transition row for the ACKNOWLEDGED-while-acknowledgeable branch, one for the
        // method's own final transition to ACKNOWLEDGED.
        verify(jobRunStateTransitionRepository, times(2)).save(any());
    }

    @Test
    void acknowledgingANonAcknowledgeableRunOnlyRecordsTheFinalTransition() {
        final var entity = jobRunEntity(JobRunState.DONE, null);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        stubNoRaceTransition();

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.ACKNOWLEDGED, Instant.now());

        verify(jobRunStateTransitionRepository, times(1)).save(any());
    }

    @Test
    void anAlreadyFinishedRunIsNotModifiedByAnotherFinishedState() {
        final var alreadyFinishedAt = Instant.now().minusSeconds(120);
        final var entity = jobRunEntity(JobRunState.DONE, alreadyFinishedAt);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.ERROR, Instant.now());

        assertEquals(alreadyFinishedAt, entity.finishedAt());
        verify(jobRunRepository, never()).save(any());
        verifyNoInteractions(jobRunStateTransitionRepository);
    }

    @Test
    void transitioningToAFinishedStateSetsFinishedAt() {
        final var entity = jobRunEntity(JobRunState.BUSY, null);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        stubNoRaceTransition();
        final var transitionedAt = Instant.now();

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.DONE, transitionedAt);

        assertEquals(transitionedAt, entity.finishedAt());
        assertEquals(JobRunState.DONE, entity.latestState());
    }

    @Test
    void transitioningToARunningStateClearsFinishedAt() {
        final var entity = jobRunEntity(JobRunState.SCHEDULED, null);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        stubNoRaceTransition();

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.BUSY, Instant.now());

        assertNull(entity.finishedAt());
        assertEquals(JobRunState.BUSY, entity.latestState());
    }

    @Test
    void aConcurrentlySavedNewerTransitionWinsOverTheOneJustRequested() {
        final var entity = jobRunEntity(JobRunState.BUSY, null);
        when(jobRunRepository.findById(JOB_RUN_ID)).thenReturn(Optional.of(entity));
        final var racingTransition = mock(JobRunStateTransitionEntity.class);
        when(racingTransition.state()).thenReturn(JobRunState.ERROR);
        when(jobRunStateTransitionRepository.findFirstByJobRunIdOrderByTransitionedAtDesc(
                        JOB_RUN_ID))
                .thenReturn(racingTransition);

        jobDataService.updateJobRunState(JOB_RUN_ID, JobRunState.DONE, Instant.now());

        // The race-corrected state (ERROR) wins over what this call requested (DONE).
        assertEquals(JobRunState.ERROR, entity.latestState());
    }

    @Test
    void getPropertiesSkipsStoredKeysAndValuesThisVersionDoesNotKnow() {
        // As stored by a newer version: an enum value and a property this version lacks.
        when(jobPropertyRepository.findAllByJobId(1))
                .thenReturn(
                        Stream.of(
                                storedProperty("QUEUE_BEHAVIOR", "SOME_FUTURE_BEHAVIOR"),
                                storedProperty("SOME_FUTURE_PROPERTY", "x"),
                                storedProperty("ALLOW_PARALLEL_RUNS", "true")));

        final var properties = jobDataService.getProperties(1);

        assertEquals(
                Set.of(JobPropertyDefinitions.ALLOW_PARALLEL_RUNS.createProperty(true)),
                Set.copyOf(properties));
    }

    private static JobPropertyEntity storedProperty(final String key, final String value) {
        final var entity = new JobPropertyEntity();
        ReflectionTestUtils.setField(entity, "jobId", 1);
        ReflectionTestUtils.setField(entity, "key", key);
        ReflectionTestUtils.setField(entity, "value", value);
        return entity;
    }

    @Test
    void allowDistinctIgnoresTheTriggerTypeWhateverTheMapperNamesIt() {
        final var queue = mock(JobQueuedRunRepository.class);
        final var service =
                jobDataService(
                        queue,
                        JsonMapper.builder()
                                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                                .build());
        final var waiting =
                new JobQueuedRunEntity(
                        1, null, "1.0.0", triggeredBy(TriggerType.FIXED_RATE), Set.of(), false);
        ReflectionTestUtils.setField(waiting, "jobQueuedRunId", 7);
        ReflectionTestUtils.setField(waiting, "createdAt", Instant.now());
        ReflectionTestUtils.setField(waiting, "updatedAt", Instant.now());
        when(queue.findByJobIdAndQueueStateInOrderByCreatedAtAsc(eq(1), any()))
                .thenReturn(List.of(waiting));

        final var result =
                service.tryQueueNewRun(
                        1,
                        null,
                        "1.0.0",
                        triggeredBy(TriggerType.PG_LISTEN),
                        Set.of(),
                        JobQueueBehavior.ALLOW_DISTINCT,
                        false);

        assertFalse(result.queued());
        verify(queue, never()).save(any());
    }

    private static JobRunArguments triggeredBy(final TriggerType triggerType) {
        return new JobRunArguments(false, triggerType, null, null, null);
    }

    private void stubNoRaceTransition() {
        when(jobRunStateTransitionRepository.findFirstByJobRunIdOrderByTransitionedAtDesc(
                        JOB_RUN_ID))
                .thenReturn(null);
    }

    private static JobRunEntity jobRunEntity(
            final JobRunState latestState, final @Nullable Instant finishedAt) {
        final var entity =
                new JobRunEntity(
                        1, "1.0.0", JobRunnerKey.CURRENT, Instant.now(), new JobRunArguments());
        ReflectionTestUtils.setField(entity, "id", JOB_RUN_ID);
        entity.setLatestState(latestState);
        entity.setFinishedAt(finishedAt);
        return entity;
    }
}
