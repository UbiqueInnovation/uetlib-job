package ch.uetlib.job.service.triggers;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Profiles;
import org.springframework.mock.env.MockEnvironment;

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
    void matchesOnADaemonWithoutProfiles() {
        assertTrue(matches());
    }

    @Test
    void matchesWithTriggersDisabled() {
        // job-disable-triggers keeps the coordinator (and status API) but stops it competing.
        assertTrue(matches(TriggerCoordinatorService.JOB_DISABLE_TRIGGERS_PROFILE));
    }

    @Test
    void doesNotMatchWithTheNoPrimaryProfile() {
        assertFalse(matches(TriggerCoordinatorService.NO_PRIMARY_PROFILE));
    }

    @Test
    void doesNotMatchOnADedicatedJobRunPod() {
        assertFalse(matches("job-run"));
    }

    private static boolean matches(final String... activeProfiles) {
        final var environment = new MockEnvironment();
        environment.setActiveProfiles(activeProfiles);
        return environment.acceptsProfiles(Profiles.of(ANNOTATION_VALUE));
    }
}
