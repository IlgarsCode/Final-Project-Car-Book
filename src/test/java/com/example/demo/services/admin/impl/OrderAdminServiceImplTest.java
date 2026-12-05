package com.example.demo.services.admin.impl;

import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.Car;
import com.example.demo.model.Order;
import com.example.demo.model.OrderItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.repository.OrderItemRepository;
import com.example.demo.repository.OrderRepository;
import com.example.demo.services.AvailabilityService;
import com.example.demo.services.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderAdminServiceImplTest {

    @Mock OrderRepository orderRepository;
    @Mock OrderItemRepository orderItemRepository;
    @Mock EmailService emailService;
    @Mock AvailabilityService availabilityService;

    @InjectMocks OrderAdminServiceImpl service;

    private Order order;

    @BeforeEach
    void setUp() {
        order = new Order();
        order.setId(42L);
        order.setPickupDate(LocalDate.of(2030, 2, 1));
        order.setDropoffDate(LocalDate.of(2030, 2, 3));
        Car car = new Car();
        car.setId(7L);
        OrderItem oi = new OrderItem();
        oi.setCar(car);
        oi.setOrder(order);
        order.getItems().add(oi);
        when(orderRepository.findByIdForUpdate(42L)).thenReturn(Optional.of(order));
    }

    @Test
    void reactivatingACanceledOrderLocksAndRechecksExcludingItself() {
        order.setStatus(OrderStatus.CANCELED);

        service.updateStatus(42L, OrderStatus.APPROVED);

        verify(availabilityService).lockCarsAndAssertAvailable(
                List.of(7L), order.getPickupDate(), order.getDropoffDate(), 42L);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.APPROVED);
        verify(emailService).sendOrderStatusChanged(order, OrderStatus.CANCELED);
    }

    @Test
    void transitionsBetweenBlockingStatusesNeedNoNewReservation() {
        order.setStatus(OrderStatus.PAID);

        service.updateStatus(42L, OrderStatus.APPROVED);

        verifyNoInteractions(availabilityService);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.APPROVED);
    }

    @Test
    void releasingAnOrderNeedsNoCheck() {
        order.setStatus(OrderStatus.APPROVED);

        service.updateStatus(42L, OrderStatus.CANCELED);

        verifyNoInteractions(availabilityService);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    void conflictingReactivationLeavesOrderUnchanged() {
        order.setStatus(OrderStatus.CANCELED);
        doThrow(new CarUnavailableException(List.of(7L), "busy"))
                .when(availabilityService).lockCarsAndAssertAvailable(any(), any(), any(), any());

        assertThatThrownBy(() -> service.updateStatus(42L, OrderStatus.PENDING))
                .isInstanceOf(CarUnavailableException.class);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        verify(orderRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }
}
