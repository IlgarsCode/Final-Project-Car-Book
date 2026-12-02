package com.example.demo.services.impl;

import com.example.demo.model.*;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.PaymentFinalizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceImplTest {

    @Mock PaymentRepository paymentRepository;
    @Mock OrderRepository orderRepository;
    @Mock UserRepository userRepository;
    @Mock PaymentFinalizationService paymentFinalizationService;

    @InjectMocks PaymentServiceImpl service;

    private Payment payment;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(1L);
        user.setEmail("customer@example.com");
        Order order = new Order();
        order.setId(10L);
        order.setUser(user);
        payment = new Payment();
        payment.setId(20L);
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.PROCESSING);
        payment.setCreatedAt(LocalDateTime.now().minusSeconds(10));

        when(userRepository.findByEmailIgnoreCase("customer@example.com")).thenReturn(Optional.of(user));
        when(paymentRepository.findById(20L)).thenReturn(Optional.of(payment));
    }

    @Test
    void providerSuccessIsHandedToTheFinalizationBean() {
        Payment finalized = new Payment();
        when(paymentFinalizationService.finalizePayment(20L, 10L, PaymentStatus.SUCCEEDED)).thenReturn(finalized);

        assertThat(service.pollAndMaybeFinalize("customer@example.com", 20L)).isSameAs(finalized);
        verify(paymentRepository, never()).save(any());   // no state change outside the finalization transaction
    }

    @Test
    void declinedTestCardIsHandedOverAsFailed() {
        payment.setFailureReason("WILL_FAIL");

        service.pollAndMaybeFinalize("customer@example.com", 20L);

        verify(paymentFinalizationService).finalizePayment(20L, 10L, PaymentStatus.FAILED);
    }

    @Test
    void providerStillProcessingDoesNotFinalize() {
        payment.setCreatedAt(LocalDateTime.now());

        assertThat(service.pollAndMaybeFinalize("customer@example.com", 20L)).isSameAs(payment);
        verifyNoInteractions(paymentFinalizationService);
    }

    @Test
    void terminalPaymentIsReturnedWithoutFinalizing() {
        payment.setStatus(PaymentStatus.CANCELED);

        assertThat(service.pollAndMaybeFinalize("customer@example.com", 20L).getStatus())
                .isEqualTo(PaymentStatus.CANCELED);
        verifyNoInteractions(paymentFinalizationService);
    }
}
