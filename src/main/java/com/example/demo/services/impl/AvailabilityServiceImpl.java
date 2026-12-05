package com.example.demo.services.impl;

import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.Car;
import com.example.demo.model.OrderStatus;
import com.example.demo.repository.CarRepository;
import com.example.demo.repository.OrderItemRepository;
import com.example.demo.repository.OrderRepository;
import com.example.demo.services.AvailabilityService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AvailabilityServiceImpl implements AvailabilityService {

    private final OrderItemRepository orderItemRepository;
    private final OrderRepository orderRepository;
    private final CarRepository carRepository;

    @Override
    public boolean isCarAvailable(Long carId, LocalDate pickupDate, LocalDate dropoffDate) {
        if (carId == null || pickupDate == null || dropoffDate == null) return false;
        if (dropoffDate.isBefore(pickupDate)) return false;

        boolean busy = orderItemRepository.existsActiveRentalOverlap(
                carId, OrderStatus.CAR_BLOCKING_STATUSES, pickupDate, dropoffDate
        );

        return !busy;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCarsAndAssertAvailable(Collection<Long> carIds,
                                           LocalDate pickupDate,
                                           LocalDate dropoffDate,
                                           Long excludeOrderId) {
        if (carIds == null || carIds.isEmpty()) return;
        if (pickupDate == null || dropoffDate == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tarixlər boş ola bilməz");
        }

        // 1) Deterministic lock order (ascending id, no duplicates) so that two transactions that need
        //    overlapping sets of cars always lock them in the same order -> no lock-order deadlock.
        List<Long> sortedIds = carIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();

        Map<Long, Car> lockedCars = new LinkedHashMap<>();
        for (Long id : sortedIds) {
            Car car = carRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Avtomobil tapılmadı: " + id));
            lockedCars.put(id, car);
        }

        // 2) Re-check overlaps only AFTER all locks are held. Under READ COMMITTED each statement takes a new
        //    snapshot, so this query sees every order committed by a transaction that held these locks before us.
        List<Long> busyIds = (excludeOrderId == null)
                ? orderRepository.findBusyCarIdsInRange(
                        sortedIds, pickupDate, dropoffDate, OrderStatus.CAR_BLOCKING_STATUSES)
                : orderRepository.findBusyCarIdsInRangeExcludingOrder(
                        sortedIds, pickupDate, dropoffDate, OrderStatus.CAR_BLOCKING_STATUSES, excludeOrderId);

        if (busyIds != null && !busyIds.isEmpty()) {
            List<Long> busySorted = new ArrayList<>(busyIds);
            busySorted.sort(null);
            String titles = busySorted.stream()
                    .map(lockedCars::get)
                    .filter(Objects::nonNull)
                    .map(Car::getTitle)
                    .collect(Collectors.joining(", "));
            throw new CarUnavailableException(busySorted,
                    "Seçilmiş tarixlərdə bu avtomobil artıq rezerv olunub: " + titles);
        }
    }
}
