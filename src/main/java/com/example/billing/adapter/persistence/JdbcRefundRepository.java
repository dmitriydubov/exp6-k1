package com.example.billing.adapter.persistence;

import com.example.billing.application.RefundRepository;
import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundChange;
import com.example.billing.domain.RefundStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for payment refunds; transitions out of {@code PENDING} are conditional updates.
 */
public class JdbcRefundRepository extends JdbcPendingRecordRepository<Refund, RefundChange> implements RefundRepository {

    private static final String COLUMNS = "id, payment_id, idempotency_key, amount, status, gateway_refund_id, "
            + "failure_reason, created_at, updated_at";

    private static final OrderedQueries ORDERED = new OrderedQueries(
            "SELECT " + COLUMNS + " FROM refunds WHERE payment_id = :parent ORDER BY seq ASC",
            "SELECT " + COLUMNS + " FROM refunds WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit");

    public JdbcRefundRepository(JdbcClient jdbc) {
        super(jdbc, "refunds", COLUMNS, "payment_id", ORDERED);
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return listByParent(paymentId);
    }

    @Override
    public Money sumPendingAmount(String paymentId) {
        BigDecimal sum = jdbc().sql("SELECT COALESCE(SUM(amount), 0) FROM refunds WHERE payment_id = :paymentId AND status = 'PENDING'")
                .param("paymentId", paymentId)
                .query(BigDecimal.class)
                .single();
        return Money.ofDecimal(sum);
    }

    @Override
    protected Map<String, Object> insertColumns(Refund refund) {
        return JdbcRepositorySupport.params(
                "id", refund.id(),
                "payment_id", refund.paymentId(),
                "idempotency_key", refund.idempotencyKey(),
                "amount", JdbcRepositorySupport.decimal(refund.amount()),
                "status", refund.status().name(),
                "gateway_refund_id", refund.gatewayRefundId(),
                "failure_reason", refund.failureReason(),
                "created_at", JdbcRepositorySupport.toUtc(refund.createdAt()),
                "updated_at", JdbcRepositorySupport.toUtc(refund.updatedAt()));
    }

    @Override
    protected Map<String, Object> changeColumns(RefundChange change) {
        return JdbcRepositorySupport.params(
                "status", change.status().name(),
                "gateway_refund_id", change.gatewayRefundId(),
                "failure_reason", change.failureReason(),
                "updated_at", JdbcRepositorySupport.toUtc(change.updatedAt()));
    }

    @Override
    protected Refund map(ResultSet rs) throws SQLException {
        return new Refund(
                rs.getString("id"),
                rs.getString("payment_id"),
                rs.getString("idempotency_key"),
                JdbcRepositorySupport.readMoney(rs, "amount"),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getString("gateway_refund_id"),
                rs.getString("failure_reason"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }
}
