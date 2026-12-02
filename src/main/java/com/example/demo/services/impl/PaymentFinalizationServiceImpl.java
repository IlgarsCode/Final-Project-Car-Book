package com.example.demo.services.impl;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.Payment;
import com.example.demo.model.PaymentStatus;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.services.CartService;
import com.example.demo.services.EmailService;
import com.example.demo.services.PaymentFinalizationService;
import com.example.demo.util.AfterCommit;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentFinalizationServiceImpl implements PaymentFinalizationService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final CartService cartService;
    private final EmailService emailService;
    private final EntityManager entityManager;

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Payment finalizePayment(Long paymentId, Long orderId, PaymentStatus providerResult) {
        if (providerResult != PaymentStatus.SUCCEEDED && providerResult != PaymentStatus.FAILED) {
            throw new IllegalArgumentException("Provider result must be SUCCEEDED or FAILED: " + providerResult);
        }

        // 1) Same order-row lock as OrderAdminServiceImpl.updateStatus -> the two serialize.
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order tapılmadı"));
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment tapılmadı"));

        // 2) With open-session-in-view the caller may already have loaded these entities (before the lock).
        //    A query does not overwrite the state of an already managed entity, so reload the committed
        //    state now that the lock is held (READ COMMITTED: a new statement sees all committed changes).
        entityManager.refresh(order);
        entityManager.refresh(payment);

        if (payment.getOrder() == null || !orderId.equals(payment.getOrder().getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment bu order-ə aid deyil");
        }

        // 3) Already finalized (e.g. by a concurrent poll that held the lock before us) -> nothing to do.
        if (payment.getStatus() != PaymentStatus.PROCESSING) {
            return payment;
        }

        LocalDateTime now = LocalDateTime.now();
        OrderStatus current = order.getStatus();

        // 4) Never overwrite a status that does not accept a payment result (CANCELED, COMPLETED, APPROVED, PAID).
        if (current == null || !current.acceptsPaymentResult()) {
            payment.setStatus(PaymentStatus.CANCELED);
            payment.setFailureReason("Order status " + current + " does not accept a payment result");
            payment.setCompletedAt(now);
            paymentRepository.save(payment);
            log.info("Payment CANCELED (order not eligible). paymentId={}, orderId={}, orderStatus={}",
                    paymentId, orderId, current);
            return payment;
        }

        // Initialise what the after-commit emails need while the persistence context is certainly open.
        String customerEmail = order.getUser().getEmail();

        if (providerResult == PaymentStatus.SUCCEEDED) {
            payment.setStatus(PaymentStatus.SUCCEEDED);
            payment.setCompletedAt(now);
            paymentRepository.save(payment);

            order.setStatus(OrderStatus.PAID);
            orderRepository.save(order);

            cartService.clearCart(customerEmail);

            AfterCommit.run(() -> {
                try {
                    emailService.sendPaymentSucceeded(payment);
                    emailService.notifyAdminNewPaidOrder(payment);
                } catch (Exception ex) {
                    log.error("Mail trigger error (SUCCEEDED). paymentId={}, orderId={}", paymentId, orderId, ex);
                }
            });
            log.info("Payment finalized SUCCEEDED. paymentId={}, orderId={}", paymentId, orderId);
        } else {
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason("Card declined");
            payment.setCompletedAt(now);
            paymentRepository.save(payment);

            order.setStatus(OrderStatus.PAYMENT_FAILED);
            orderRepository.save(order);

            AfterCommit.run(() -> {
                try {
                    emailService.sendPaymentFailed(payment);
                } catch (Exception ex) {
                    log.error("Mail trigger error (FAILED). paymentId={}, orderId={}", paymentId, orderId, ex);
                }
            });
            log.info("Payment finalized FAILED. paymentId={}, orderId={}", paymentId, orderId);
        }
        return payment;
    }
}
