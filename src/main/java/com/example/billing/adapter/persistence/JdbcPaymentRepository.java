package com.example.billing.adapter.persistence;

import com.example.billing.application.PaymentRepository;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentBalance;
import com.example.billing.domain.PaymentChange;
import com.example.billing.domain.PaymentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for gateway payments; transitions out of {@code PENDING} are conditional updates.
 */
public class JdbcPaymentRepository extends JdbcPendingRecordRepository<Payment, PaymentChange> implements PaymentRepository {

    private static final String COLUMNS = "id, invoice_id, account_id, idempotency_key, amount, refunded_amount, status, "
            + "charge_id, failure_reason, attempts, created_at, updated_at";

    private static final OrderedQueries ORDERED = new OrderedQueries(
            "SELECT " + COLUMNS + " FROM payments WHERE invoice_id = :parent ORDER BY seq ASC",
            "SELECT " + COLUMNS + " FROM payments WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq ASC LIMIT :limit");

    public JdbcPaymentRepository(JdbcClient jdbc) {
        super(jdbc, "payments", COLUMNS, "invoice_id", ORDERED);
    }

    @Override
    public Optional<Payment> lockById(String id) {
        return one("id = :id FOR UPDATE", Map.of("id", id));
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return one("invoice_id = :invoiceId AND status = 'PENDING'", Map.of("invoiceId", invoiceId));
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return listByParent(invoiceId);
    }

    @Override
    public void updateBalance(String id, PaymentBalance balance) {
        String sql = "UPDATE payments SET refunded_amount = :refunded, status = :status, updated_at = :updatedAt WHERE id = :id";
        JdbcRepositorySupport.execute(jdbc(), sql, JdbcRepositorySupport.params(
                "refunded", JdbcRepositorySupport.decimal(balance.refundedAmount()),
                "status", balance.status().name(),
                "updatedAt", JdbcRepositorySupport.toUtc(balance.updatedAt()),
                "id", id));
    }

    @Override
    protected Map<String, Object> insertColumns(Payment payment) {
        return JdbcRepositorySupport.params(
                "id", payment.id(),
                "invoice_id", payment.invoiceId(),
                "account_id", payment.accountId(),
                "idempotency_key", payment.idempotencyKey(),
                "amount", JdbcRepositorySupport.decimal(payment.amount()),
                "refunded_amount", JdbcRepositorySupport.decimal(payment.refundedAmount()),
                "status", payment.status().name(),
                "charge_id", payment.chargeId(),
                "failure_reason", payment.failureReason(),
                "attempts", payment.attempts(),
                "created_at", JdbcRepositorySupport.toUtc(payment.createdAt()),
                "updated_at", JdbcRepositorySupport.toUtc(payment.updatedAt()));
    }

    @Override
    protected Payment map(ResultSet rs) throws SQLException {
        return new Payment(
                rs.getString("id"),
                rs.getString("invoice_id"),
                rs.getString("account_id"),
                rs.getString("idempotency_key"),
                JdbcRepositorySupport.readMoney(rs, "amount"),
                JdbcRepositorySupport.readMoney(rs, "refunded_amount"),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("charge_id"),
                rs.getString("failure_reason"),
                rs.getInt("attempts"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }

    @Override
    protected Map<String, Object> changeColumns(PaymentChange change) {
        return JdbcRepositorySupport.params(
                "status", change.status().name(),
                "charge_id", change.chargeId(),
                "failure_reason", change.failureReason(),
                "attempts", change.attempts(),
                "updated_at", JdbcRepositorySupport.toUtc(change.updatedAt()));
    }
}
