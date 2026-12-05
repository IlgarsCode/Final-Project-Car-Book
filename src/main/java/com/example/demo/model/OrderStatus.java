package com.example.demo.model;

import java.util.List;

public enum OrderStatus {
    PENDING,
    PAID,
    PAYMENT_FAILED,
    APPROVED,
    CANCELED,
    COMPLETED;

    /**
     * Statuses in which an order still holds its cars for its date range.
     * PAYMENT_FAILED is included because the customer can retry the payment
     * (PaymentServiceImpl.startPayment) and the order can still become PAID.
     */
    public static final List<OrderStatus> CAR_BLOCKING_STATUSES =
            List.of(PENDING, PAID, PAYMENT_FAILED, APPROVED);

    /**
     * The only order statuses a payment result may be applied to. Allowed finalization transitions:
     * PENDING -> PAID | PAYMENT_FAILED, PAYMENT_FAILED -> PAID | PAYMENT_FAILED.
     * Any other status (PAID, APPROVED, CANCELED, COMPLETED) is never overwritten by a payment result.
     */
    public static final List<OrderStatus> PAYMENT_RESULT_ACCEPTING_STATUSES =
            List.of(PENDING, PAYMENT_FAILED);

    public boolean blocksCar() {
        return CAR_BLOCKING_STATUSES.contains(this);
    }

    public boolean acceptsPaymentResult() {
        return PAYMENT_RESULT_ACCEPTING_STATUSES.contains(this);
    }
}
