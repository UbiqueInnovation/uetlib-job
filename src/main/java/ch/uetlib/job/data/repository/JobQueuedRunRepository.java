package ch.uetlib.job.data.repository;

import ch.uetlib.job.model.entity.JobQueuedRunEntity;
import ch.uetlib.job.model.queue.JobRunQueueState;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface JobQueuedRunRepository
        extends JpaRepository<JobQueuedRunEntity, Integer>,
                JpaSpecificationExecutor<JobQueuedRunEntity> {

    List<JobQueuedRunEntity> findAllByQueueState(JobRunQueueState queueState);

    List<JobQueuedRunEntity> findByJobIdAndQueueStateInOrderByCreatedAtAsc(
            int jobId, Collection<JobRunQueueState> queueStates);

    // Deletes are single conditional statements to avoid TOCTOU / race condition issues.

    /**
     * Never deletes a {@code BaseStateJob} continuation, which would strand its run; callers must
     * also exclude {@code RUNNING}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.jobId IN :jobIds AND j.jobRunId IS NULL AND j.queueState IN :states
            """)
    int deleteFreshRunsOfJobsInStates(
            Collection<Integer> jobIds, Collection<JobRunQueueState> states);

    /**
     * Deletes a single row only while it is still {@code state} <em>and</em> represents a fresh
     * run, so an admin delete cannot strand an in-flight {@code BaseStateJob} continuation.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.jobQueuedRunId = :id AND j.jobRunId IS NULL AND j.queueState = :state
            """)
    int deleteFreshRunIfInState(int id, JobRunQueueState state);

    Optional<JobQueuedRunEntity> findByJobRunIdAndQueueState(
            int jobRunId, JobRunQueueState queueState);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.jobQueuedRunId = :id AND j.queueState = :state
            """)
    int deleteIfInState(int id, JobRunQueueState state);

    /** Deletes every row in the given state, regardless of job - for bulk acknowledge-all. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM JobQueuedRunEntity j WHERE j.queueState = :state")
    int deleteAllInState(JobRunQueueState state);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.jobQueuedRunId = :id
              AND j.jobRunId = :jobRunId
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.RUNNING
            """)
    int deleteRunning(int id, int jobRunId);

    Optional<JobQueuedRunEntity> findFirstByOrderByCreatedAtAsc();

    Optional<JobQueuedRunEntity> findFirstByOrderByCreatedAtDesc();

    @Query(
            """
            SELECT q
            FROM JobQueuedRunEntity q
            WHERE q.queueState = :state
            ORDER BY q.allowParallelRun DESC, COALESCE(q.priority, 0) DESC, q.createdAt ASC
            """)
    Slice<JobQueuedRunEntity> findByQueueStateOrderedByPriority(
            JobRunQueueState state, Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = :newState, j.runner = :runner, j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id AND j.queueState = :previousState
            """)
    int updateStateAndRunner(
            int id,
            JobRunQueueState previousState,
            JobRunQueueState newState,
            String runner,
            Instant now);

    /**
     * Links a claimed row to its run and moves it to {@link JobRunQueueState#RUNNING}. Conditional,
     * so it cannot resurrect a row that is no longer claimed.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.RUNNING,
                j.jobRunId = :jobRunId, j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CLAIMED
            """)
    int linkRunAndMarkRunning(int id, int jobRunId, Instant now);

    /**
     * Sends a {@code BaseStateJob} continuation's own row back to {@code QUEUED} for its target
     * runner.
     *
     * <p>Note: allowParallelRun applies to fresh runs only, so the continuation drops it.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED,
                j.runner = null, j.allowParallelRun = false, j.updatedAt = :now
            WHERE j.jobRunId = :jobRunId
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.RUNNING
            """)
    int requeueRunningRunForReprocessing(int jobRunId, Instant now);

    /**
     * Marks a single still-{@link JobRunQueueState#QUEUED} row {@link JobRunQueueState#CANCELLED},
     * unconditionally - unlike the time-based {@link #expireStaleQueuedRunsForJobs(Collection,
     * Instant, Instant)}.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CANCELLED, j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
            """)
    int cancelQueuedRunById(int id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = :resetState, j.runner = null, j.updatedAt = :now
            WHERE j.jobId IN :jobIds AND j.queueState = :staleState AND j.updatedAt < :staleBefore
            """)
    int resetStaleClaimsForJobs(
            Collection<Integer> jobIds,
            JobRunQueueState staleState,
            JobRunQueueState resetState,
            Instant staleBefore,
            Instant now);

    /**
     * Cancels {@code QUEUED} rows idle since {@code staleBefore}; a row an instance waits to run is
     * touched ({@link #touchQueuedRun}), so it survives.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CANCELLED, j.updatedAt = :now
            WHERE j.jobId IN :jobIds AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
              AND j.updatedAt < :staleBefore
            """)
    int expireStaleQueuedRunsForJobs(Collection<Integer> jobIds, Instant staleBefore, Instant now);

    /**
     * {@link #expireStaleQueuedRunsForJobs}, but only non-live daemon versions.
     *
     * @param liveVersions must not be empty.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CANCELLED, j.updatedAt = :now
            WHERE j.jobId IN :jobIds AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
              AND j.updatedAt < :staleBefore
              AND j.versionTag NOT IN :liveVersions
            """)
    int expireStaleQueuedRunsOfVersionsNotInForJobs(
            Collection<Integer> jobIds,
            Instant staleBefore,
            Collection<String> liveVersions,
            Instant now);

    /** Locks the row until the transaction ends, so it can be changed based on what was read. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM JobQueuedRunEntity j WHERE j.jobQueuedRunId = :id")
    Optional<JobQueuedRunEntity> findByIdForUpdate(int id);

    List<JobQueuedRunEntity> findAllByQueueStateAndVersionTagAndUpdatedAtBefore(
            JobRunQueueState queueState, String versionTag, Instant updatedBefore);

    /**
     * {@link #touchQueuedRun} for many rows
     *
     * @param ids must not be empty.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.updatedAt = :now
            WHERE j.jobQueuedRunId IN :ids
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
            """)
    int touchQueuedRuns(Collection<Integer> ids, Instant now);

    /** Marks a still-{@code QUEUED} row as wanted by an instance waiting to run it. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
            """)
    int touchQueuedRun(int id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.jobId IN :jobIds AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CANCELLED
              AND j.updatedAt < :retainAfter
            """)
    int deleteOldCancelledQueuedRunsForJobs(Collection<Integer> jobIds, Instant retainAfter);

    /**
     * For rows whose job this build doesn't know; {@code knownJobIds} must not be empty, as {@code
     * NOT IN ()} is invalid SQL.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            DELETE FROM JobQueuedRunEntity j
            WHERE j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.CANCELLED
              AND j.updatedAt < :retainAfter
              AND j.jobId NOT IN :knownJobIds
            """)
    int deleteOldCancelledQueuedRunsForUnknownJobs(
            Collection<Integer> knownJobIds, Instant retainAfter);

    /**
     * Unconditional reset to {@code QUEUED}, restoring {@code jobRunId} as it was before the claim.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.queueState = :newState, j.runner = null, j.jobRunId = :jobRunId, j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id
            """)
    void forceReset(int id, JobRunQueueState newState, @Nullable Integer jobRunId, Instant now);

    /**
     * Only ever updates a {@link JobRunQueueState#QUEUED} row's priority: once a row is claimed (or
     * running), a runner already has it, so reordering it is meaningless.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.priority = :priority
            WHERE j.jobQueuedRunId = :id AND j.queueState = :allowedState
            """)
    int updatePriority(int id, @Nullable Integer priority, JobRunQueueState allowedState);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            """
            UPDATE JobQueuedRunEntity j
            SET j.allowParallelRun = true, j.updatedAt = :now
            WHERE j.jobQueuedRunId = :id
              AND j.queueState = ch.uetlib.job.model.queue.JobRunQueueState.QUEUED
              AND j.jobRunId IS NULL
            """)
    int setAllowallowParallelRun(int id, Instant now);
}
