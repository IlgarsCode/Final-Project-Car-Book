package com.example.demo.services.impl;

import com.example.demo.dto.payment.PaymentConfirmDto;
import com.example.demo.model.*;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.PaymentFinalizationService;
import com.example.demo.services.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentServiceImpl implements PaymentService {

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final PaymentFinalizationService paymentFinalizationService;

    @Override
    public Payment startPayment(String userEmail, Long orderId) {

        var user = userRepository.findByEmailIgnoreCase(userEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User tapılmadı"));

        var order = orderRepository.findByIdAndUser_Id(orderId, user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order tapılmadı"));

        if (order.getStatus() == OrderStatus.PAID) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bu order artıq ödənilib");
        }
        if (order.getStatus() == OrderStatus.CANCELED || order.getStatus() == OrderStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bu order üçün payment mümkün deyil");
        }

        var last = paymentRepository.findTopByOrder_IdOrderByIdDesc(order.getId()).orElse(null);
        if (last != null && last.getStatus() == PaymentStatus.PROCESSING) {
            return last;
        }

        Payment p = new Payment();
        p.setOrder(order);
        p.setAmount(order.getTotalAmount());
        p.setCurrency("USD");
        p.setStatus(PaymentStatus.PROCESSING);
        p.setIntentId("pi_" + UUID.randomUUID().toString().replace("-", ""));
        p.setFailureReason(null);
        p.setCompletedAt(null);

        Payment saved = paymentRepository.save(p);
        log.info("✅ Payment started. paymentId={}, orderId={}, user={}", saved.getId(), order.getId(), userEmail);
        return saved;
    }

    @Override
    public Payment confirmAndProcess(String userEmail, Long paymentId, PaymentConfirmDto dto) {

        Payment p = getPaymentForUser(userEmail, paymentId);

        if (p.getStatus() != PaymentStatus.PROCESSING) return p;

        String clean = dto.getCardNumber() == null ? "" : dto.getCardNumber().replace(" ", "").trim();

        if ("4000000000000002".equals(clean)) {
            p.setFailureReason("WILL_FAIL");
        } else {
            p.setFailureReason(null);
        }

        Payment saved = paymentRepository.save(p);
        log.info("✅ Payment confirm saved. paymentId={}, willFail={}", saved.getId(),
                "WILL_FAIL".equalsIgnoreCase(saved.getFailureReason()));
        return saved;
    }

    @Override
    public Payment getPaymentForUser(String userEmail, Long paymentId) {
        var user = userRepository.findByEmailIgnoreCase(userEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User tapılmadı"));

        Payment p = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment tapılmadı"));

        if (p.getOrder() == null || p.getOrder().getUser() == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Payment order əlaqəsi pozulub");
        }

        if (!p.getOrder().getUser().getId().equals(user.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return p;
    }

    /**
     * Not transactional on purpose:
     * 1) ownership check + provider result are obtained WITHOUT an open transaction or any lock
     *    (a real provider would be an HTTP call here);
     * 2) the result is applied by {@link PaymentFinalizationService#finalizePayment} - a separate bean,
     *    so the call goes through the Spring transactional proxy (no self-invocation).
     */
    @Override
    public Payment pollAndMaybeFinalize(String userEmail, Long paymentId) {
        Payment p = getPaymentForUser(userEmail, paymentId);

        if (p.getStatus() != PaymentStatus.PROCESSING) return p;

        PaymentStatus providerResult = queryProviderResult(p);
        if (providerResult == PaymentStatus.PROCESSING) return p;

        return paymentFinalizationService.finalizePayment(p.getId(), p.getOrder().getId(), providerResult);
    }

    /**
     * Simulated provider ("FAKE"): the result is available 2 seconds after the payment was created;
     * the test card 4000000000000002 (marked WILL_FAIL in confirmAndProcess) is declined.
     * Must stay outside any transaction.
     */
    private PaymentStatus queryProviderResult(Payment p) {
        long seconds = Duration.between(p.getCreatedAt(), LocalDateTime.now()).getSeconds();
        if (seconds < 2) return PaymentStatus.PROCESSING;
        return "WILL_FAIL".equalsIgnoreCase(p.getFailureReason()) ? PaymentStatus.FAILED : PaymentStatus.SUCCEEDED;
    }
}
