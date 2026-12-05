package com.example.demo.services;

import java.time.LocalDate;
import java.util.Collection;

public interface AvailabilityService {

    /** Read-only availability check (no locking). Suitable for UI hints only. */
    boolean isCarAvailable(Long carId, LocalDate pickupDate, LocalDate dropoffDate);

    /**
     * Locks the given cars (pessimistic write lock, ascending id order) and then checks that none of them
     * has a car-blocking order overlapping [pickupDate, dropoffDate].
     * <p>
     * Must be called inside an existing READ COMMITTED transaction; the locks are held until that transaction
     * ends, so the caller must persist its order in the same transaction.
     *
     * @param excludeOrderId order to ignore in the overlap check (or {@code null})
     * @throws com.example.demo.exception.CarUnavailableException if at least one car is already booked
     */
    void lockCarsAndAssertAvailable(Collection<Long> carIds,
                                    LocalDate pickupDate,
                                    LocalDate dropoffDate,
                                    Long excludeOrderId);
}
