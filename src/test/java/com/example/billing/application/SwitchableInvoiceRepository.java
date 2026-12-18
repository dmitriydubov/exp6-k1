package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Invoice repository that records row locks and can refuse the conditional transition to {@code PAID}.
 */
public final class SwitchableInvoiceRepository implements InvoiceRepository {

    private final InvoiceRepository delegate;
    private final List<String> locked = new ArrayList<>();
    private boolean refusePaidTransition;

    public SwitchableInvoiceRepository(InvoiceRepository delegate) {
        this.delegate = delegate;
    }

    @Override
    public Optional<Invoice> findById(String id) {
        return delegate.findById(id);
    }

    @Override
    public Optional<Invoice> lockById(String id) {
        locked.add(id);
        return delegate.lockById(id);
    }

    @Override
    public List<Invoice> findByAccount(String accountId) {
        return delegate.findByAccount(accountId);
    }

    @Override
    public List<Invoice> findBySubscription(String subscriptionId) {
        return delegate.findBySubscription(subscriptionId);
    }

    @Override
    public void insert(Invoice invoice) {
        delegate.insert(invoice);
    }

    @Override
    public void updateStatus(String id, InvoiceStatus status, Instant paidAt) {
        delegate.updateStatus(id, status, paidAt);
    }

    @Override
    public boolean markPaidIfOpen(String id, Instant paidAt) {
        return !refusePaidTransition && delegate.markPaidIfOpen(id, paidAt);
    }

    public void refusePaidTransition() {
        this.refusePaidTransition = true;
    }

    public List<String> lockedIds() {
        return List.copyOf(locked);
    }
}
