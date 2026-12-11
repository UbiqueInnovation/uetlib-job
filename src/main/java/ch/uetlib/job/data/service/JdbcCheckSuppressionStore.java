package ch.uetlib.job.data.service;

import ch.uetlib.monitoring.check.suppression.CheckSuppression;
import ch.uetlib.monitoring.check.suppression.CheckSuppressionStore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Keeps uetlib-monitoring's check suppressions in {@code t_check_suppression}, so that they survive
 * restarts and are shared between instances, instead of its in-memory default.
 */
@Repository
public class JdbcCheckSuppressionStore implements CheckSuppressionStore {

    private static final RowMapper<CheckSuppression> ROW_MAPPER =
            (resultSet, rowNum) ->
                    new CheckSuppression(
                            UUID.fromString(resultSet.getString("pk_check_suppression_id")),
                            resultSet.getString("check_name"),
                            resultSet.getString("item_key"),
                            CheckSuppression.Until.valueOf(resultSet.getString("until_condition")),
                            resultSet.getTimestamp("expires_at").toInstant(),
                            resultSet.getString("comment"),
                            resultSet.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcCheckSuppressionStore(final JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<CheckSuppression> findAll() {
        return jdbcTemplate.query(
                """
                select pk_check_suppression_id, check_name, item_key, until_condition, expires_at,
                       comment, created_at
                from t_check_suppression
                order by created_at
                """,
                ROW_MAPPER);
    }

    @Override
    public void save(final CheckSuppression suppression) {
        jdbcTemplate.update(
                """
                insert into t_check_suppression (pk_check_suppression_id, check_name, item_key,
                                                 until_condition, expires_at, comment, created_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """,
                ps -> {
                    ps.setString(1, suppression.id().toString());
                    ps.setString(2, suppression.checkName());
                    ps.setString(3, suppression.itemKey());
                    ps.setString(4, suppression.until().name());
                    ps.setTimestamp(5, Timestamp.from(suppression.expiresAt()));
                    ps.setString(6, suppression.comment());
                    ps.setTimestamp(7, Timestamp.from(suppression.createdAt()));
                });
    }

    @Override
    public void delete(final Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "delete from t_check_suppression where pk_check_suppression_id = ?",
                ids,
                ids.size(),
                (ps, id) -> ps.setString(1, id.toString()));
    }
}
