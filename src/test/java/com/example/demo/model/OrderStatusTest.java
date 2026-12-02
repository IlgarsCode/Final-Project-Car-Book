package com.example.demo.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderStatusTest {

    @Test
    void liveOrdersBlockTheCar() {
        assertThat(OrderStatus.CAR_BLOCKING_STATUSES)
                .containsExactlyInAnyOrder(OrderStatus.PENDING, OrderStatus.PAID,
                        OrderStatus.PAYMENT_FAILED, OrderStatus.APPROVED);
        assertThat(OrderStatus.PAID.blocksCar()).isTrue();
        assertThat(OrderStatus.PAYMENT_FAILED.blocksCar()).isTrue();
    }

    @Test
    void onlyPendingAndPaymentFailedAcceptAPaymentResult() {
        assertThat(OrderStatus.PAYMENT_RESULT_ACCEPTING_STATUSES)
                .containsExactlyInAnyOrder(OrderStatus.PENDING, OrderStatus.PAYMENT_FAILED);
        for (OrderStatus s : List.of(OrderStatus.PAID, OrderStatus.APPROVED, OrderStatus.CANCELED, OrderStatus.COMPLETED)) {
            assertThat(s.acceptsPaymentResult()).as(s.name()).isFalse();
        }
    }

    @Test
    void finishedOrdersReleaseTheCar() {
        assertThat(OrderStatus.CANCELED.blocksCar()).isFalse();
        assertThat(OrderStatus.COMPLETED.blocksCar()).isFalse();
    }
}
