package ch.uetlib.job.model.properties.enums;

/** Defines what happens when a new run is requested to be put in the queue. */
public enum JobQueueBehavior {
    /**
     * Most restrictive. New entry will only be added to queue if the job is completely idle: no run
     * queued, claimed, or running.
     */
    DISCARD_IF_RUNNING,

    /** New entries will only be added if no run is currently queued/claimed. */
    DISCARD_NEW,

    /** Replaces the queued entry with the new one; a claimed run is left alone. */
    REPLACE_RUN,

    /**
     * <b>This is the default.</b> A new entry is put in the queue, if no queued/claimed entry has
     * the same arguments.
     */
    ALLOW_DISTINCT,

    /** No limit - every request entry is put in the queued. */
    ALLOW_MULTIPLE
}
