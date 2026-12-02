package com.example.demo.services.impl;

import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.Car;
import com.example.demo.model.OrderStatus;
import com.example.demo.repository.CarRepository;
import com.example.demo.repository.OrderItemRepository;
import com.example.demo.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AvailabilityServiceImplTest {

    private static final LocalDate FROM = LocalDate.of(2030, 1, 10);
    private static final LocalDate TO = LocalDate.of(2030, 1, 12);

    @Mock OrderItemRepository orderItemRepository;
    @Mock OrderRepository orderRepository;
    @Mock CarRepository carRepository;

    @InjectMocks AvailabilityServiceImpl service;

    private static Car car(long id, String title) {
        Car c = new Car();
        c.setId(id);
        c.setTitle(title);
        return c;
    }

    @Test
    void locksCarsInAscendingIdOrderWithoutDuplicatesThenChecksOverlap() {
        when(carRepository.findByIdForUpdate(any())).thenAnswer(inv -> Optional.of(car(inv.getArgument(0), "car")));
        when(orderRepository.findBusyCarIdsInRange(anyList(), any(), any(), anyList())).thenReturn(List.of());

        service.lockCarsAndAssertAvailable(List.of(7L, 3L, 7L, 5L), FROM, TO, null);

        InOrder order = inOrder(carRepository, orderRepository);
        order.verify(carRepository).findByIdForUpdate(3L);
        order.verify(carRepository).findByIdForUpdate(5L);
        order.verify(carRepository).findByIdForUpdate(7L);
        // the overlap check must run only after every lock is held
        order.verify(orderRepository).findBusyCarIdsInRange(
                List.of(3L, 5L, 7L), FROM, TO, OrderStatus.CAR_BLOCKING_STATUSES);
        verify(carRepository, times(3)).findByIdForUpdate(any());
        verifyNoMoreInteractions(carRepository);
    }

    @Test
    void throwsConflictListingBusyCars() {
        when(carRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(car(1L, "BMW X5")));
        when(carRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(car(2L, "Kia Rio")));
        when(orderRepository.findBusyCarIdsInRange(anyList(), any(), any(), anyList())).thenReturn(List.of(2L));

        assertThatThrownBy(() -> service.lockCarsAndAssertAvailable(List.of(2L, 1L), FROM, TO, null))
                .isInstanceOfSatisfying(CarUnavailableException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getBusyCarIds()).containsExactly(2L);
                    assertThat(ex.getReason()).contains("Kia Rio").doesNotContain("BMW X5");
                });
    }

    @Test
    void usesExcludingQueryWhenReactivatingAnOrder() {
        when(carRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(car(4L, "car")));
        when(orderRepository.findBusyCarIdsInRangeExcludingOrder(anyList(), any(), any(), anyList(), eq(99L)))
                .thenReturn(List.of());

        service.lockCarsAndAssertAvailable(List.of(4L), FROM, TO, 99L);

        verify(orderRepository).findBusyCarIdsInRangeExcludingOrder(
                List.of(4L), FROM, TO, OrderStatus.CAR_BLOCKING_STATUSES, 99L);
        verify(orderRepository, never()).findBusyCarIdsInRange(anyList(), any(), any(), anyList());
    }

    @Test
    void unknownCarIsRejectedBeforeAnyOverlapCheck() {
        when(carRepository.findByIdForUpdate(8L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.lockCarsAndAssertAvailable(List.of(8L), FROM, TO, null))
                .isInstanceOf(ResponseStatusException.class)
                .isNotInstanceOf(CarUnavailableException.class);
        verifyNoInteractions(orderRepository);
    }

    @Test
    void emptyCarListDoesNothing() {
        service.lockCarsAndAssertAvailable(List.of(), FROM, TO, null);
        verifyNoInteractions(carRepository, orderRepository);
    }

    @Test
    void readOnlyCheckUsesSharedBlockingStatuses() {
        when(orderItemRepository.existsActiveRentalOverlap(5L, OrderStatus.CAR_BLOCKING_STATUSES, FROM, TO))
                .thenReturn(true);

        assertThat(service.isCarAvailable(5L, FROM, TO)).isFalse();
    }
}
