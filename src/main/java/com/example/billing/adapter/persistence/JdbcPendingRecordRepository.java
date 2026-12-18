package com.example.billing.adapter.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Storage shared by records that belong to a parent under an idempotency key and leave {@code PENDING} once:
 * lists and batches are ordered by the identity column {@code seq}, and a change of the lifecycle columns
 * {@code C} is written only while the row is still {@code PENDING}.
 */
abstract class JdbcPendingRecordRepository<T, C> {

    private static final String ID = "id";

    private final JdbcClient jdbc;
    private final String table;
    private final String select;
    private final String parentColumn;

    JdbcPendingRecordRepository(JdbcClient jdbc, String table, String columns, String parentColumn) {
        this.jdbc = jdbc;
        this.table = table;
        this.select = "SELECT " + columns + " FROM " + table + " WHERE ";
        this.parentColumn = parentColumn;
    }

    public Optional<T> findById(String id) {
        return one("id = :id", Map.of(ID, id));
    }

    public Optional<T> findByIdempotencyKey(String parentId, String idempotencyKey) {
        return one(parentColumn + " = :parent AND idempotency_key = :key",
                JdbcRepositorySupport.params("parent", parentId, "key", idempotencyKey));
    }

    public List<T> findStuckPending(Instant createdAtOrBefore, int limit) {
        String condition = "status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit";
        return JdbcRepositorySupport.queryList(jdbc, select + condition, JdbcRepositorySupport.params(
                "cutoff", JdbcRepositorySupport.toUtc(createdAtOrBefore), "limit", limit), this::map);
    }

    public void insert(T record) {
        JdbcRepositorySupport.insertValues(jdbc, table, insertColumns(record));
    }

    public boolean updateIfPending(String id, C change) {
        Map<String, Object> values = changeColumns(change);
        String assignments = values.keySet().stream()
                .map(column -> column + " = :" + column)
                .collect(Collectors.joining(", "));
        values.put(ID, id);
        String sql = "UPDATE " + table + " SET " + assignments + " WHERE id = :id AND status = 'PENDING'";
        return JdbcRepositorySupport.execute(jdbc, sql, values) == 1;
    }

    protected abstract Map<String, Object> insertColumns(T record);

    protected abstract Map<String, Object> changeColumns(C change);

    protected abstract T map(ResultSet rs) throws SQLException;

    protected List<T> listByParent(String parentId) {
        String condition = parentColumn + " = :parent ORDER BY seq ASC";
        return JdbcRepositorySupport.queryList(jdbc, select + condition, Map.of("parent", parentId), this::map);
    }

    protected Optional<T> one(String condition, Map<String, Object> params) {
        return JdbcRepositorySupport.queryOptional(jdbc, select + condition, params, this::map);
    }

    protected JdbcClient jdbc() {
        return jdbc;
    }
}
