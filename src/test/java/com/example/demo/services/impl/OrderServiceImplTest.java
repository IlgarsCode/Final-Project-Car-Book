package com.example.demo.services.impl;

import com.example.demo.dto.checkout.CheckoutCreateDto;
import com.example.demo.dto.enums.PricingRateType;
import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.*;
import com.example.demo.repository.CartRepository;
import com.example.demo.repository.LocationRepository;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.AvailabilityService;
import com.example.demo.services.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    private static final LocalDate PICKUP = LocalDate.of(2030, 1, 1);
    private static final LocalDate DROPOFF = LocalDate.of(2030, 1, 4);

    @Mock UserRepository userRepository;
    @Mock CartRepository cartRepository;
    @Mock OrderRepository orderRepository;
    @Mock LocationRepository locationRepository;
    @Mock EmailService emailService;
    @Mock AvailabilityService availabilityService;

    @InjectMocks OrderServiceImpl service;

    private Cart cart;
    private CheckoutCreateDto dto;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(1L);
        user.setEmail("user@example.com");

        cart = new Cart();
        cart.setId(10L);
        cart.setUser(user);

        dto = new CheckoutCreateDto();
        dto.setPickupLocationId(100L);
        dto.setDropoffLocationId(200L);
        dto.setPickupDate(PICKUP);
        dto.setDropoffDate(DROPOFF);
        dto.setPickupTime("10:00");
        dto.setDropoffTime("12:30");

        when(userRepository.findByEmailIgnoreCase("user@example.com")).thenReturn(Optional.of(user));
        when(cartRepository.findByUser_Id(1L)).thenReturn(Optional.of(cart));
        when(locationRepository.findById(100L)).thenReturn(Optional.of(location("Baku Airport")));
        when(locationRepository.findById(200L)).thenReturn(Optional.of(location("City Center")));
    }

    private static Location location(String name) {
        Location l = new Location();
        l.setName(name);
        return l;
    }

    private void addItem(long carId, PricingRateType type, String unitPrice, String surcharge) {
        Car car = new Car();
        car.setId(carId);
        car.setTitle("Car " + carId);
        CartItem ci = new CartItem();
        ci.setCart(cart);
        ci.setCar(car);
        ci.setRateType(type);
        ci.setUnitPriceSnapshot(new BigDecimal(unitPrice));
        ci.setFuelSurchargePerHourSnapshot(new BigDecimal(surcharge));
        ci.setQuantity(1);
        cart.getItems().add(ci);
    }

    @Test
    void locksCartCarsBeforeSavingAndKeepsExistingPriceCalculation() {
        addItem(5L, PricingRateType.DAILY, "50.00", "0");
        addItem(3L, PricingRateType.HOURLY, "10.00", "2.00");
        addItem(9L, PricingRateType.LEASING, "1000.00", "0");
        when(orderRepository.findMaxUserOrderNo(1L)).thenReturn(4L);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order order = service.checkout("user@example.com", dto);

        InOrder inOrder = inOrder(availabilityService, orderRepository, emailService);
        inOrder.verify(availabilityService).lockCarsAndAssertAvailable(List.of(5L, 3L, 9L), PICKUP, DROPOFF, null);
        inOrder.verify(orderRepository).save(any(Order.class));
        inOrder.verify(emailService).sendOrderCreatedPending(order);

        // DAILY: 50 x 3 days = 150; HOURLY: (10 + 2) x ceil(74.5 h) = 12 x 75 = 900; LEASING: 1000 x 1 month
        assertThat(order.getItems()).extracting(OrderItem::getLineTotal)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("150"), new BigDecimal("900"), new BigDecimal("1000"));
        assertThat(order.getTotalAmount()).isEqualByComparingTo("2050");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getUserOrderNo()).isEqualTo(5L);
        assertThat(order.getRentalDays()).isEqualTo(3);
        assertThat(order.getPickupLocation()).isEqualTo("Baku Airport");
    }

    @Test
    void conflictAbortsCheckoutWithoutSavingOrEmailing() {
        addItem(5L, PricingRateType.DAILY, "50.00", "0");
        doThrow(new CarUnavailableException(List.of(5L), "busy"))
                .when(availabilityService).lockCarsAndAssertAvailable(any(), any(), any(), any());

        assertThatThrownBy(() -> service.checkout("user@example.com", dto))
                .isInstanceOf(CarUnavailableException.class);

        verify(orderRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }
}
