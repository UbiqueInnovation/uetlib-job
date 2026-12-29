package ch.uetlib.job.model.input;

import static java.util.Objects.requireNonNull;

import ch.uetlib.core.io.FileProvider;
import ch.uetlib.job.model.JobRun;
import ch.uetlib.job.model.JobRunInput;

import jakarta.validation.constraints.NotBlank;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.codec.digest.MessageDigestAlgorithms;

import java.io.IOException;

public record JobRunInputDeclaration(int jobRunId, @NotBlank String path, @NotBlank String hash) {

    public JobRunInputDeclaration(final int jobRunId, final String path) {
        this(jobRunId, path, "[no-hash]");
    }

    public static JobRunInputDeclaration from(
            final JobRun jobRun, final String path, final FileProvider file) throws IOException {
        return new JobRunInputDeclaration(
                jobRun.id(),
                path,
                new DigestUtils(MessageDigestAlgorithms.SHA3_512).digestAsHex(file.file()));
    }

    public static JobRunInputDeclaration from(final JobRunInput input) {
        return new JobRunInputDeclaration(
                requireNonNull(input.getRunId()),
                requireNonNull(input.getName()),
                requireNonNull(input.getHash()));
    }
}
