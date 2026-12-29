package ch.uetlib.job;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ch.uetlib.core.io.FileProvider;
import ch.uetlib.core.service.DataAndFileProvider;
import ch.uetlib.job.data.service.JobDataService;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunContext;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.entity.JobRunInputEntity;
import ch.uetlib.job.model.input.JobRunInputDeclaration;
import ch.uetlib.job.model.properties.JobProperties;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.service.inputs.JobRunInputManager;
import ch.uetlib.storage.output.Output;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/** Skipping, saving and cleaning up the input files. */
class BaseInputJobTest {

    private static final JobClassAndId JOB = new JobClassAndId(1, InputJob.class.getName());
    private static final int LAST_RUN_ID = 10;
    private static final int RUN_ID = 11;
    private static final String VERSION = "1.0.0";
    private static final String FILE = "stations.csv";

    /** SHA3-512 of "a", so hashes saved by earlier versions of the library stay valid. */
    private static final String HASH_OF_A =
            "697f2d856172cb8309d6b8b97dac4de344b549d4dee61edfb4962d8698b7fa80"
                    + "3f4f93ff24393586e28b5b957ac3d1d369420ce53332712f997bd336d09ab02a";

    private final JobDataService jobDataService = mock(JobDataService.class);
    private final JobRunInputManager jobRunInputManager = mock(JobRunInputManager.class);
    private final ApplicationContext applicationContext = mock(ApplicationContext.class);
    private final Map<String, String> uploads = new HashMap<>();

    @BeforeEach
    void setUp() throws IOException {
        final var buildProperties = new Properties();
        buildProperties.setProperty("version", VERSION);
        when(applicationContext.getBean(JobDataService.class)).thenReturn(jobDataService);
        when(applicationContext.getBean(JobRunInputManager.class)).thenReturn(jobRunInputManager);
        when(applicationContext.getBean(BuildProperties.class))
                .thenReturn(new BuildProperties(buildProperties));
        // The file is gone after the run, so its content has to be read during the upload.
        doAnswer(
                        invocation -> {
                            final JobRunInputDeclaration declaration = invocation.getArgument(0);
                            final Output output = invocation.getArgument(1);
                            try (final var inputStream = output.read()) {
                                uploads.put(
                                        declaration.path(),
                                        new String(
                                                inputStream.readAllBytes(),
                                                StandardCharsets.UTF_8));
                            }
                            return null;
                        })
                .when(jobRunInputManager)
                .saveToStorage(any(), any());
    }

    @Test
    void theFirstRunSavesTheFilesAndProcessesTheData() throws Exception {
        final var job = new InputJob("a");

        assertEquals(JobRunState.DONE, job.run(context(false)));

        assertEquals(List.of("a"), job.processed);
        assertEquals(Map.of(FILE, "a"), uploads);
        verify(jobRunInputManager)
                .saveToDatabase(
                        argThat((Collection<JobRunInputDeclaration> inputs) ->
                                List.copyOf(inputs)
                                        .equals(
                                                List.of(
                                                        new JobRunInputDeclaration(
                                                                RUN_ID, FILE, HASH_OF_A)))));
        job.assertFilesDeleted(1);
    }

    @Test
    void unchangedFilesAreSkipped() throws Exception {
        stubLastRun(VERSION, FILE, HASH_OF_A);
        final var job = new InputJob("a");

        assertEquals(JobRunState.SKIPPED, job.run(context(false)));

        assertTrue(job.processed.isEmpty());
        verifyNoInteractions(jobRunInputManager);
        job.assertFilesDeleted(1);
    }

    @Test
    void changedFilesAreProcessed() throws Exception {
        stubLastRun(VERSION, FILE, HASH_OF_A);
        final var job = new InputJob("b");

        assertEquals(JobRunState.DONE, job.run(context(false)));

        assertEquals(List.of("b"), job.processed);
    }

    @Test
    void renamedFilesAreProcessed() throws Exception {
        stubLastRun(VERSION, "other.csv", HASH_OF_A);
        final var job = new InputJob("a");

        assertEquals(JobRunState.DONE, job.run(context(false)));
    }

    @Test
    void aForceRunProcessesUnchangedFiles() throws Exception {
        stubLastRun(VERSION, FILE, HASH_OF_A);
        final var job = new InputJob("a");

        assertEquals(JobRunState.DONE, job.run(context(true)));
    }

    @Test
    void aNewVersionProcessesUnchangedFiles() throws Exception {
        stubLastRun("0.9.0", FILE, HASH_OF_A);
        final var job = new InputJob("a");

        assertEquals(JobRunState.DONE, job.run(context(false)));
    }

    @Test
    void aJobWithoutFilesIsNeverSkipped() throws Exception {
        stubLastRun(VERSION, FILE, HASH_OF_A);
        final var job =
                new InputJob("a") {
                    @Override
                    protected DataAndFileProvider<String> loadInputs() {
                        return DataAndFileProvider.of("a");
                    }
                };

        assertEquals(JobRunState.DONE, job.run(context(false)));

        assertTrue(uploads.isEmpty());
    }

    @Test
    void aFailedDownloadIsRetriedAndLeavesNoFileBehind() throws Exception {
        final var job = new InputJob("a");
        job.failingDownloads = 2;

        assertEquals(JobRunState.DONE, job.run(context(false)));

        assertEquals(Map.of(FILE, "a"), uploads);
        job.assertFilesDeleted(3);
    }

    @Test
    void aRunFailsOnceTheRetriesAreUsedUp() throws Exception {
        final var job = new InputJob("a");
        job.failingDownloads = Integer.MAX_VALUE;
        final var context = context(false);

        final var exception = assertThrows(RuntimeException.class, () -> job.run(context));

        assertInstanceOf(IOException.class, exception.getCause());
        assertTrue(job.processed.isEmpty());
        verifyNoInteractions(jobRunInputManager);
        job.assertFilesDeleted(3);
    }

    @Test
    void filesAreDeletedIfProcessingFails() throws Exception {
        final var job =
                new InputJob("a") {
                    @Override
                    protected JobRunState processInputs(final String data) {
                        throw new IllegalStateException("processing failed");
                    }
                };
        final var context = context(false);

        assertThrows(IllegalStateException.class, () -> job.run(context));

        job.assertFilesDeleted(1);
    }

    @Test
    void withoutUploadTheFilesAreOnlyDeclared() throws Exception {
        final var job =
                new InputJob("a") {
                    @Override
                    protected boolean isInputFileUploadEnabled() {
                        return false;
                    }
                };

        assertEquals(JobRunState.DONE, job.run(context(false)));

        assertTrue(uploads.isEmpty());
        verify(jobRunInputManager).saveToDatabase(anyCollection());
    }

    private void stubLastRun(final String version, final String fileName, final String hash) {
        when(jobDataService.findLatestJobRunByState(JOB.id(), JobRunState.DONE))
                .thenReturn(Optional.of(jobRun(LAST_RUN_ID, version, JobRunState.DONE)));
        when(jobDataService.findJobRunInputs(LAST_RUN_ID))
                .thenReturn(
                        List.of(
                                JobRunInputEntity.from(
                                        new JobRunInputDeclaration(LAST_RUN_ID, fileName, hash))));
    }

    private static JobRunContext context(final boolean forceRun) {
        return new JobRunContext(
                JOB,
                jobRun(RUN_ID, VERSION, JobRunState.BUSY),
                new JobRunArguments(forceRun),
                new JobProperties(List.of()));
    }

    private static JobRun jobRun(final int id, final String version, final JobRunState state) {
        return new JobRun(
                id,
                JOB.id(),
                version,
                Instant.now(),
                null,
                state,
                JobRunnerKey.CURRENT,
                null,
                null);
    }

    /** Downloads its file on first use, like a job reading from a URL would. */
    private class InputJob extends BaseInputJob<String> {

        private final String content;
        private final List<Path> files = new ArrayList<>();
        final List<String> processed = new ArrayList<>();
        int failingDownloads = 0;

        InputJob(final String content) {
            super(applicationContext);
            this.content = content;
        }

        @Override
        protected DataAndFileProvider<String> loadInputs() throws Exception {
            final var file = FileProvider.of(this::download);
            return DataAndFileProvider.of(content, FILE, new RecordingFileProvider(file, files));
        }

        private ByteArrayInputStream download() throws IOException {
            if (failingDownloads > 0) {
                failingDownloads--;
                throw new IOException("download failed");
            }
            return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        protected JobRunState processInputs(final String data) {
            files.forEach(file -> assertEquals(file.equals(files.getLast()), Files.exists(file)));
            processed.add(data);
            return JobRunState.DONE;
        }

        @Override
        protected RetryTemplate retryTemplate() {
            return new RetryTemplate(
                    RetryPolicy.builder().maxRetries(2).delay(Duration.ZERO).build());
        }

        void assertFilesDeleted(final int expectedFiles) {
            assertEquals(expectedFiles, files.size());
            files.forEach(file -> assertFalse(Files.exists(file), file + " still exists"));
        }
    }

    /** Remembers the temporary files, also of failed downloads. */
    private record RecordingFileProvider(FileProvider delegate, List<Path> files)
            implements FileProvider {

        @Override
        public File file() throws IOException {
            try {
                return delegate.file();
            } finally {
                final var path = delegate.file().toPath();
                if (!files.contains(path)) {
                    files.add(path);
                }
            }
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
