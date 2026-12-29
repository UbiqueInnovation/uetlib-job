package ch.uetlib.job.model.client.queue;

/** For the codes without details. */
public record SimpleReason(JobQueuedReasonCode code) implements JobQueuedReason {}
