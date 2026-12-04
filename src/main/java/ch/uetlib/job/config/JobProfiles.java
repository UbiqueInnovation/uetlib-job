package ch.uetlib.job.config;

/** Spring profiles shared by trigger coordination and the job status endpoints. */
public final class JobProfiles {

    public static final String NO_PRIMARY = "job-no-primary";
    public static final String PRIMARY_CANDIDATE = "!job-run & !" + NO_PRIMARY;

    private JobProfiles() {}
}
