package ch.uetlib.job.data.service;

import static org.junit.jupiter.api.Assertions.*;

import ch.uetlib.job.data.BaseJobDatabaseTest;
import ch.uetlib.job.service.inputs.JobRunInputManager;
import ch.uetlib.monitoring.check.suppression.CheckSuppression;
import ch.uetlib.monitoring.check.suppression.CheckSuppression.Until;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Check suppressions survive the round trip through every database. */
class JdbcCheckSuppressionStoreDatabaseTest extends BaseJobDatabaseTest {

    // MySQL and MariaDB timestamps have a precision of seconds
    private static final Instant EARLIER =
            Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
    private static final Instant LATER = EARLIER.plusSeconds(60);
    private static final Instant EXPIRY = EARLIER.plus(Duration.ofDays(1));

    @Autowired JdbcCheckSuppressionStore store;
    @MockitoBean JobRunInputManager jobRunInputManager;

    @Test
    void savedSuppressionsAreFoundInCreationOrder() {
        final var later =
                new CheckSuppression(
                        UUID.randomUUID(),
                        null,
                        "job:ch.example.MyJob",
                        Until.PASSED,
                        EXPIRY,
                        null,
                        LATER);
        final var earlier =
                new CheckSuppression(
                        UUID.randomUUID(),
                        "JobErrorStateCheck",
                        "job:ch.example.OtherJob",
                        Until.MANUAL,
                        EXPIRY,
                        "Known issue, fixed with the next release",
                        EARLIER);

        store.save(later);
        store.save(earlier);

        assertEquals(List.of(earlier, later), store.findAll());
    }

    @Test
    void deleteRemovesOnlyTheGivenSuppressions() {
        final var deleted = suppression("JobErrorStateCheck");
        final var kept = suppression("JobWarningStateCheck");
        store.save(deleted);
        store.save(kept);

        store.delete(Set.of(deleted.id(), UUID.randomUUID()));
        store.delete(Set.of());

        assertEquals(List.of(kept), store.findAll());
    }

    private static CheckSuppression suppression(final String checkName) {
        return new CheckSuppression(
                UUID.randomUUID(), checkName, null, Until.MANUAL, EXPIRY, null, EARLIER);
    }
}
