package ch.uetlib.job.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.uetlib.job.commands.JobApplicationArgsParser;
import ch.uetlib.job.commands.JobApplicationJobToStartArgs;
import ch.uetlib.job.model.JobClassAndId;
import ch.uetlib.job.model.JobRun;
import ch.uetlib.job.model.JobRunArguments;
import ch.uetlib.job.model.JobRunArgumentsAdditionalData;
import ch.uetlib.job.model.JobRunArgumentsAdditionalDataString;
import ch.uetlib.job.model.JobRunContext;
import ch.uetlib.job.model.JobRunState;
import ch.uetlib.job.model.k8s.KubernetesContext;
import ch.uetlib.job.model.k8s.KubernetesJobRunContext;
import ch.uetlib.job.model.properties.JobProperties;
import ch.uetlib.job.model.properties.JobProperty;
import ch.uetlib.job.model.properties.JobPropertyDefinitions;
import ch.uetlib.job.model.properties.enums.JobRunnerKey;
import ch.uetlib.job.service.core.ClassLoaderService;
import ch.uetlib.job.testjob.TestJob;

import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.models.V1Container;
import io.kubernetes.client.openapi.models.V1Pod;
import io.kubernetes.client.openapi.models.V1PodSpec;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

/** The command line of the dedicated pod, read back the way the pod does it. */
class KubernetesJobWrapperTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ApplicationContext applicationContext = mock(ApplicationContext.class);

    @Test
    void thePodCanReadAdditionalDataOfATopLevelClass() throws Exception {
        final var additionalData = new JobRunArgumentsAdditionalDataString("data");

        assertEquals(additionalData, additionalDataReadInPod(additionalData));
    }

    @Test
    void thePodCanReadAdditionalDataOfANestedClass() throws Exception {
        final var additionalData = new NestedAdditionalData(42);

        assertEquals(additionalData, additionalDataReadInPod(additionalData));
    }

    private Object additionalDataReadInPod(final JobRunArgumentsAdditionalData additionalData)
            throws ClassNotFoundException {
        when(applicationContext.getBean(JsonMapper.class)).thenReturn(jsonMapper);
        when(applicationContext.getClassLoader()).thenReturn(getClass().getClassLoader());

        final var args = argsReadInPod(new JobRunArguments(false, additionalData));

        final var additionalDataClass =
                new ClassLoaderService(applicationContext)
                        .getClassForName(args.additionalDataClassName());
        return jsonMapper.readValue(args.additionalDataString(), additionalDataClass);
    }

    private JobApplicationJobToStartArgs argsReadInPod(final JobRunArguments arguments) {
        final var container =
                new KubernetesJobWrapper(applicationContext, new TestJob())
                        .mainContainer(context(arguments));
        // The image's entry point consumes the leading "--".
        final var args = container.getArgs().stream().skip(1).toArray(String[]::new);
        return new JobApplicationArgsParser().parse(args).orElseThrow().jobToStart();
    }

    private static KubernetesJobRunContext context(final JobRunArguments arguments) {
        final var job = new JobClassAndId(1, TestJob.class);
        final var jobRun =
                new JobRun(
                        99,
                        job.id(),
                        "1.0.0",
                        Instant.now(),
                        null,
                        JobRunState.SCHEDULED,
                        JobRunnerKey.DEDICATED_K8S_JOB,
                        null,
                        arguments);
        final var properties =
                new JobProperties(
                        List.of(
                                castProperty(
                                        JobPropertyDefinitions.K8S_REQUESTS_CPU.createProperty(
                                                "1")),
                                castProperty(
                                        JobPropertyDefinitions.K8S_REQUESTS_MEMORY.createProperty(
                                                "1Gi"))));
        final var currentPod =
                new V1Pod().spec(new V1PodSpec().addContainersItem(new V1Container().name("app")));
        return new KubernetesJobRunContext(
                new JobRunContext(job, jobRun, arguments, properties),
                new KubernetesContext(mock(ApiClient.class), "test-namespace", currentPod));
    }

    @SuppressWarnings("unchecked")
    private static JobProperty<Object> castProperty(final JobProperty<?> property) {
        return (JobProperty<Object>) property;
    }

    record NestedAdditionalData(int value) implements JobRunArgumentsAdditionalData {}
}
