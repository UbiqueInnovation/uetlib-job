package ch.uetlib.job.controller;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.stringContainsInOrder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.uetlib.job.exception.ManualTriggerNotAllowedException;
import ch.uetlib.job.model.JobQueuedRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.client.JobInstanceInfosContainer;
import ch.uetlib.job.model.client.JobQueueEntryInfo;
import ch.uetlib.job.model.client.JobQueueInfosContainer;
import ch.uetlib.job.model.client.queue.JobQueuedReason;
import ch.uetlib.job.model.client.queue.RunnerGroupFullReason;
import ch.uetlib.job.model.client.queue.TaintsMissingReason;
import ch.uetlib.job.model.queue.JobRunQueueState;
import ch.uetlib.job.model.queue.QueueNewRunResult;
import ch.uetlib.job.model.queue.QueueSubmissionFailure;
import ch.uetlib.job.model.queue.QueueSubmissionSuccess;
import ch.uetlib.job.model.response.SuccessResponse;
import ch.uetlib.job.service.controller.JobControllerService;
import ch.uetlib.job.service.instance.JobInstanceIdentity;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The controller's only real logic: manual-trigger/replay error handling, file-download responses
 * and naming the instance that served a response.
 */
class UetlibJobStatusControllerTest {

    private final JobControllerService jobControllerService = mock(JobControllerService.class);
    private final UetlibJobStatusController controller =
            new UetlibJobStatusController(
                    jobControllerService,
                    new JobInstanceIdentity("instance-a", Set.of(), Instant.now()));

    @Test
    void upReturnsNoContent() {
        assertEquals(HttpStatus.NO_CONTENT, controller.up().getStatusCode());
    }

    @Test
    void jobsDelegatesToTheControllerService() {
        controller.jobs();

        verify(jobControllerService).getJobInfos();
    }

    @Test
    void cancelJobRunDelegatesToTheControllerService() {
        when(jobControllerService.cancelJobRun(5)).thenReturn(new SuccessResponse(true, "ok"));

        assertTrue(controller.cancelJobRun(5).success());
    }

    @Test
    void runQueuedallowParallelRunDelegatesToTheControllerService() {
        when(jobControllerService.runQueuedAllowParallelRun(5))
                .thenReturn(new SuccessResponse(true, "ok"));

        assertTrue(controller.runQueuedAllowParallelRun(5).success());
    }

    @Test
    void startJobReturnsOkWithTheQueuedRunWhenAllowed() throws ManualTriggerNotAllowedException {
        final var queued = queuedRun();
        when(jobControllerService.startJobManual("job", true, false))
                .thenReturn(new QueueNewRunResult(queued, true));

        final var response = controller.startJob("job", true, false);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        final var body = response.getBody();
        final var b = assertInstanceOf(QueueSubmissionSuccess.class, body);
        assertEquals(queued, b.queuedRun());
    }

    @Test
    void startJobReturnsBadRequestWhenTheQueueBehaviorKeptAnExistingRun()
            throws ManualTriggerNotAllowedException {
        when(jobControllerService.startJobManual("job", false, false))
                .thenReturn(new QueueNewRunResult(queuedRun(), false));

        final var response = controller.startJob("job", false, false);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        final var body = response.getBody();
        final var b = assertInstanceOf(QueueSubmissionFailure.class, body);
        assertTrue(b.reason().contains("keeps queue entry 1, which is already queued"));
    }

    @Test
    void startJobReturnsBadRequestWhenManualTriggerIsNotAllowed()
            throws ManualTriggerNotAllowedException {
        when(jobControllerService.startJobManual("job", false, false))
                .thenThrow(new ManualTriggerNotAllowedException("nope"));

        final var response = controller.startJob("job", false, false);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertInstanceOf(QueueSubmissionFailure.class, response.getBody());
    }

    @Test
    void enableSetsTheJobEnabledAndReturnsAConfirmation() {
        final var response = controller.enable("job");

        verify(jobControllerService).setEnabled("job", true);
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void disableSetsTheJobDisabledAndReturnsAConfirmation() {
        final var response = controller.disable("job");

        verify(jobControllerService).setEnabled("job", false);
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void getAllFilesReturnsOkWithAContentDispositionHeaderWhenFilesExist() {
        final StreamingResponseBody body = out -> {};
        when(jobControllerService.getAllFiles(5)).thenReturn(Optional.of(body));

        final var response = controller.getAllFiles(5);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        final var disposition = response.getHeaders().getFirst("Content-Disposition");
        assertNotNull(disposition);
        assertTrue(disposition.contains("files_5.zip"));
    }

    @Test
    void getAllFilesReturnsNotFoundWhenThereAreNoFiles() {
        when(jobControllerService.getAllFiles(5)).thenReturn(Optional.empty());

        assertEquals(HttpStatus.NOT_FOUND, controller.getAllFiles(5).getStatusCode());
    }

    @Test
    void getFileReturnsOkWithTheResourceWhenFound() {
        final var resource = new InputStreamResource(new ByteArrayInputStream(new byte[0]));
        when(jobControllerService.getFile(5, "a/b")).thenReturn(Optional.of(resource));

        final var response = controller.getFile(5, "/a/b");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(resource, response.getBody());
    }

    @Test
    void getFileReturnsNotFoundWhenMissing() {
        when(jobControllerService.getFile(5, "a/b")).thenReturn(Optional.empty());

        assertEquals(HttpStatus.NOT_FOUND, controller.getFile(5, "/a/b").getStatusCode());
    }

    @Test
    void replayRunWithAnExplicitJobRunIdReturnsOkWhenAllowed()
            throws ManualTriggerNotAllowedException {
        when(jobControllerService.replayJobRun("job", 5))
                .thenReturn(new QueueNewRunResult(queuedRun(), true));

        final var response = controller.replayRun("job", 5);

        verify(jobControllerService).replayJobRun("job", 5);
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void replayRunReturnsBadRequestWhenTheQueueBehaviorKeptAnExistingRun()
            throws ManualTriggerNotAllowedException {
        when(jobControllerService.replayJobRun("job", 5))
                .thenReturn(new QueueNewRunResult(queuedRun(), false));

        final var response = controller.replayRun("job", 5);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        final var body = response.getBody();
        assertNotNull(body);
        assertTrue(body.message().contains("keeps queue entry 1, which is already queued"));
    }

    @Test
    void replayRunWithAnExplicitJobRunIdReturnsBadRequestWhenDisallowed()
            throws ManualTriggerNotAllowedException {
        doThrow(new ManualTriggerNotAllowedException("nope"))
                .when(jobControllerService)
                .replayJobRun("job", 5);

        assertEquals(HttpStatus.BAD_REQUEST, controller.replayRun("job", 5).getStatusCode());
    }

    @Test
    void replayRunWithoutAJobRunIdReturnsOkWhenAllowed() throws ManualTriggerNotAllowedException {
        when(jobControllerService.replayJobRun("job"))
                .thenReturn(new QueueNewRunResult(queuedRun(), true));

        final var response = controller.replayRun("job");

        verify(jobControllerService).replayJobRun("job");
        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void replayRunWithoutAJobRunIdReturnsBadRequestWhenDisallowed()
            throws ManualTriggerNotAllowedException {
        doThrow(new ManualTriggerNotAllowedException("nope"))
                .when(jobControllerService)
                .replayJobRun("job");

        assertEquals(HttpStatus.BAD_REQUEST, controller.replayRun("job").getStatusCode());
    }

    @Test
    void instancesDelegatesToTheControllerService() {
        final var instances = new JobInstanceInfosContainer(List.of());
        when(jobControllerService.getInstances()).thenReturn(instances);

        assertEquals(instances, controller.instances());
    }

    @Test
    void everyResponseNamesTheServingInstanceAndExposesItCrossOrigin() throws Exception {
        when(jobControllerService.getInstances())
                .thenReturn(new JobInstanceInfosContainer(List.of()));

        MockMvcBuilders.standaloneSetup(controller)
                .build()
                .perform(
                        get("/v1/status/instances")
                                .header(HttpHeaders.ORIGIN, "https://status.systems.ubique.ch"))
                .andExpect(status().isOk())
                .andExpect(header().string(UetlibJobStatusController.INSTANCE_HEADER, "instance-a"))
                .andExpect(
                        header().string(
                                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                                        containsString(UetlibJobStatusController.INSTANCE_HEADER)));
    }

    @Test
    void theQueueNamesTheReasonWithItsDetailsOnlyAndOmitsItWhereThereIsNone() throws Exception {
        when(jobControllerService.getQueueInfo(any(), any(), any(), any(), any(), any()))
                .thenReturn(
                        queueOf(
                                new TaintsMissingReason(
                                        new TreeMap<>(
                                                Map.of(
                                                        "pod-a",
                                                        List.of("eu", "gpu"),
                                                        "pod-b",
                                                        List.of("eu")))),
                                new RunnerGroupFullReason("default", List.of(7, 8)),
                                null));

        MockMvcBuilders.standaloneSetup(controller)
                .build()
                .perform(get("/v1/status/queue"))
                .andExpect(status().isOk())
                .andExpect(
                        content()
                                .string(
                                        stringContainsInOrder(
                                                """
                                                "queuedReason":{"code":"TAINTS_MISSING",\
                                                "missingTaintsByInstance":\
                                                {"pod-a":["eu","gpu"],"pod-b":["eu"]}}\
                                                """,
                                                """
                                                "queuedReason":{"code":"RUNNER_GROUP_FULL",\
                                                "runnerGroup":"default",\
                                                "occupyingJobRunIds":[7,8]}\
                                                """)))
                .andExpect(jsonPath("$.elements[2].queuedReason").doesNotExist());
    }

    private static JobQueueInfosContainer queueOf(final @Nullable JobQueuedReason... reasons) {
        final var entries =
                Arrays.stream(reasons)
                        .map(reason -> JobQueueEntryInfo.from(queuedRun(), "TestJob", reason))
                        .toList();
        return new JobQueueInfosContainer(entries, entries.size(), null, null, true, true, 1);
    }

    private static JobQueuedRun queuedRun() {
        final var now = Instant.now();
        return new JobQueuedRun(
                1,
                null,
                1,
                "1.0.0",
                JobRunQueueState.QUEUED,
                null,
                null,
                now,
                now,
                Set.of(),
                new JobRunArguments(),
                false);
    }
}
