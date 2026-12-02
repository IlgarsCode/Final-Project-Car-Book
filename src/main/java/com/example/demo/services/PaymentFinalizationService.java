package com.example.demo.services;

import com.example.demo.model.Payment;
import com.example.demo.model.PaymentStatus;

/**
 * Applies an already retrieved payment-provider result in one short transaction.
 * Kept as a separate bean so that callers always go through the Spring transactional proxy.
 */
public interface PaymentFinalizationService {

    /**
     * @param providerResult {@link PaymentStatus#SUCCEEDED} or {@link PaymentStatus#FAILED}
     * @return the payment in its committed final state (CANCELED if the order no longer accepts a payment result)
     */
    Payment finalizePayment(Long paymentId, Long orderId, PaymentStatus providerResult);
}
