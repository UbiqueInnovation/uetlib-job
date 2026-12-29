package ch.uetlib.job.model.client.queue;

/** Why a queue row is still {@code QUEUED}; the first that applies. */
public enum JobQueuedReasonCode {
    /** No live instance runs the row's version. */
    VERSION_NOT_LIVE,

    /** No live instance of the row's version has all its taints. */
    TAINTS_MISSING,

    JOB_DISABLED,

    /** The row's version doesn't know the job. */
    JOB_UNKNOWN,

    /** The run needs a dedicated runner, and the only instance that could take it has none. */
    NO_DEDICATED_RUNNER,

    /** Another run of the job is under way, and this one may not run in parallel. */
    OTHER_RUN_UNDER_WAY,

    /** No instance that could take the row has a free thread in the job's runner group. */
    RUNNER_GROUP_FULL,

    /** Nothing blocks the row: it waits for the next check, or behind other rows. */
    WAITING_FOR_DISPATCH,

    /**
     * The answering instance can't tell, e.g. as the row belongs to another version than its own.
     */
    UNDETERMINED,
    ;
}
