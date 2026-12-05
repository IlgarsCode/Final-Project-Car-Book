package com.example.demo.services.impl;

import com.example.demo.model.*;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.services.CartService;
import com.example.demo.services.EmailService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentFinalizationServiceImplTest {

    @Mock OrderRepository orderRepository;
    @Mock PaymentRepository paymentRepository;
    @Mock CartService cartService;
    @Mock EmailService emailService;
    @Mock EntityManager entityManager;

    @InjectMocks PaymentFinalizationServiceImpl service;

    private Order order;
    private Payment payment;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setEmail("customer@example.com");
        order = new Order();
        order.setId(10L);
        order.setUser(user);
        payment = new Payment();
        payment.setId(20L);
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.PROCESSING);
    }

    private void stubLoads() {
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(paymentRepository.findById(20L)).thenReturn(Optional.of(payment));
    }

    @Test
    void pendingOrderAndSucceededResultBecomesPaid_lockTakenBeforePaymentStateIsRead() {
        order.setStatus(OrderStatus.PENDING);
        stubLoads();

        Payment result = service.finalizePayment(20L, 10L, PaymentStatus.SUCCEEDED);

        InOrder inOrder = inOrder(orderRepository, paymentRepository, entityManager);
        inOrder.verify(orderRepository).findByIdForUpdate(10L);
        inOrder.verify(paymentRepository).findById(20L);
        inOrder.verify(entityManager).refresh(order);
        inOrder.verify(entityManager).refresh(payment);

        assertThat(result.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(result.getCompletedAt()).isNotNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(cartService).clearCart("customer@example.com");
        verify(emailService).sendPaymentSucceeded(payment);
        verify(emailService).notifyAdminNewPaidOrder(payment);
    }

    @Test
    void pendingOrderAndFailedResultBecomesPaymentFailed() {
        order.setStatus(OrderStatus.PENDING);
        stubLoads();

        Payment result = service.finalizePayment(20L, 10L, PaymentStatus.FAILED);

        assertThat(result.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.getFailureReason()).isEqualTo("Card declined");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        verify(emailService).sendPaymentFailed(payment);
        verifyNoInteractions(cartService);
    }

    @Test
    void retryAfterFailedPaymentCanBecomePaid() {
        order.setStatus(OrderStatus.PAYMENT_FAILED);
        stubLoads();

        service.finalizePayment(20L, 10L, PaymentStatus.SUCCEEDED);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @ParameterizedTest(name = "order {0} + provider {1} -> order unchanged, payment CANCELED")
    @CsvSource({
            "CANCELED,SUCCEEDED", "CANCELED,FAILED",
            "COMPLETED,SUCCEEDED", "COMPLETED,FAILED",
            "APPROVED,SUCCEEDED", "APPROVED,FAILED",
            "PAID,SUCCEEDED", "PAID,FAILED"
    })
    void nonEligibleOrderStatusIsNeverOverwritten(OrderStatus orderStatus, PaymentStatus providerResult) {
        order.setStatus(orderStatus);
        stubLoads();

        Payment result = service.finalizePayment(20L, 10L, providerResult);

        assertThat(order.getStatus()).isEqualTo(orderStatus);
        assertThat(result.getStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(result.getFailureReason()).contains(orderStatus.name());
        assertThat(result.getCompletedAt()).isNotNull();
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(cartService, emailService);
    }

    @Test
    void alreadyFinalizedPaymentIsLeftAsIs() {
        order.setStatus(OrderStatus.PAID);
        payment.setStatus(PaymentStatus.SUCCEEDED);
        stubLoads();

        Payment result = service.finalizePayment(20L, 10L, PaymentStatus.FAILED);

        assertThat(result.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verify(paymentRepository, never()).save(any());
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(cartService, emailService);
    }

    @Test
    void paymentOfAnotherOrderIsRejected() {
        order.setStatus(OrderStatus.PENDING);
        Order other = new Order();
        other.setId(99L);
        payment.setOrder(other);
        stubLoads();

        assertThatThrownBy(() -> service.finalizePayment(20L, 10L, PaymentStatus.SUCCEEDED))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void onlySucceededOrFailedAreAcceptedAsProviderResult() {
        assertThatThrownBy(() -> service.finalizePayment(20L, 10L, PaymentStatus.PROCESSING))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.finalizePayment(20L, 10L, PaymentStatus.CANCELED))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(orderRepository, paymentRepository);
    }
}
