package ch.uetlib.job.service.triggers;

import static org.junit.jupiter.api.Assertions.*;

import ch.uetlib.job.config.UetlibJobWebSocketConfig;
import ch.uetlib.job.config.UetlibJobWebSocketHandler;
import ch.uetlib.job.controller.UetlibJobStatusController;
import ch.uetlib.job.service.controller.JobControllerService;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Profiles;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

/**
 * Evaluates the real {@code @Profile} of {@link TriggerCoordinatorService} via reflection, as
 * Spring does.
 */
class TriggerCoordinatorServiceProfileTest {

    private static final String[] ANNOTATION_VALUE =
            TriggerCoordinatorService.class.getAnnotation(Profile.class).value();

    @Test
    void theAnnotationIsStillASingleAndExpressionNotAnOrArray() {
        // A multi-element array would be an OR, silently reintroducing the original bug.
        assertEquals(1, ANNOTATION_VALUE.length);
        assertEquals(
                "!job-run & !" + TriggerCoordinatorService.NO_PRIMARY_PROFILE, ANNOTATION_VALUE[0]);
    }

    @Test
    void statusApiAndWebSocketUseTheSameProfileAsTriggerCoordination() {
        for (final var component :
                List.of(
                        UetlibJobStatusController.class,
                        JobControllerService.class,
                        UetlibJobWebSocketConfig.class,
                        UetlibJobWebSocketHandler.class)) {
            assertArrayEquals(
                    ANNOTATION_VALUE,
                    component.getAnnotation(Profile.class).value(),
                    component.getSimpleName());
        }
    }

    @Test
    void matchesWithTriggersDisabled() {
        // job-disable-triggers keeps the coordinator (and status API) but stops it competing.
        assertTrue(matches(TriggerCoordinatorService.JOB_DISABLE_TRIGGERS_PROFILE));
    }

    @Test
    void doesNotMatchOnAnOptedOutInstance() {
        assertFalse(matches(TriggerCoordinatorService.NO_PRIMARY_PROFILE));
    }

    @Test
    void matchesWithNoProfileActive() {
        assertTrue(matches());
    }

    @Test
    void doesNotMatchOnADedicatedJobRunPodEvenWithoutTriggersEnabled() {
        assertFalse(matches("job-run"));
    }

    private static boolean matches(final String... activeProfiles) {
        final var environment = new MockEnvironment();
        environment.setActiveProfiles(activeProfiles);
        return environment.acceptsProfiles(Profiles.of(ANNOTATION_VALUE));
    }
}
