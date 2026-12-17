package ch.uetlib.job.data.repository;

import ch.uetlib.job.model.entity.JobPropertyEntity;
import ch.uetlib.job.model.entity.JobPropertyId;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.stream.Stream;

@Repository
public interface JobPropertyRepository extends JpaRepository<JobPropertyEntity, JobPropertyId> {

    Stream<JobPropertyEntity> findAllByJobId(int jobId);

    Optional<JobPropertyEntity> findByJobIdAndKey(int jobId, String key);

    void deleteAllByKeyNotInAndUpdatedAtBefore(
            Collection<String> jobPropertyName, Instant updatedBefore);
}
