package com.example.demo.repository;

import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {

    List<Order> findAllByUser_IdOrderByCreatedAtDesc(Long userId);

    Optional<Order> findByIdAndUser_Id(Long id, Long userId);

    /**
     * Order row lock (PostgreSQL: FOR NO KEY UPDATE), held until the surrounding transaction ends.
     * Shared by admin status updates and payment finalization so that they serialize on the same row.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    @EntityGraph(attributePaths = {"user", "items", "items.car"})
    Optional<Order> findWithItemsById(Long id);

    @EntityGraph(attributePaths = {"items", "items.car"})
    Optional<Order> findWithItemsByUser_IdAndUserOrderNo(Long userId, Long userOrderNo);

    @Query("select coalesce(max(o.userOrderNo), 0) from Order o where o.user.id = :userId")
    long findMaxUserOrderNo(@Param("userId") Long userId);

    @Query("""
        select distinct oi.car.id
        from OrderItem oi
        join oi.order o
        where oi.car.id in :carIds
          and o.status in :statuses
          and o.pickupDate <= :dropoffDate
          and o.dropoffDate >= :pickupDate
    """)
    List<Long> findBusyCarIdsInRange(
            @Param("carIds") List<Long> carIds,
            @Param("pickupDate") LocalDate pickupDate,
            @Param("dropoffDate") LocalDate dropoffDate,
            @Param("statuses") List<OrderStatus> statuses
    );

    /** Same as {@link #findBusyCarIdsInRange} but ignores one order (used when re-activating that order). */
    @Query("""
        select distinct oi.car.id
        from OrderItem oi
        join oi.order o
        where oi.car.id in :carIds
          and o.id <> :excludeOrderId
          and o.status in :statuses
          and o.pickupDate <= :dropoffDate
          and o.dropoffDate >= :pickupDate
    """)
    List<Long> findBusyCarIdsInRangeExcludingOrder(
            @Param("carIds") List<Long> carIds,
            @Param("pickupDate") LocalDate pickupDate,
            @Param("dropoffDate") LocalDate dropoffDate,
            @Param("statuses") List<OrderStatus> statuses,
            @Param("excludeOrderId") Long excludeOrderId
    );

    long countByStatus(OrderStatus status);

    @Query("""
        select o.status as status, count(o) as cnt
        from Order o
        group by o.status
    """)
    List<StatusCountView> countByStatusGroup();

    interface StatusCountView {
        OrderStatus getStatus();
        long getCnt();
    }

    @Query("""
        select o
        from Order o
        order by o.createdAt desc
    """)
    List<Order> findLatest(Pageable pageable);

    @Query("""
        select count(o)
        from Order o
        where o.status = :status and o.createdAt between :from and :to
    """)
    long countByStatusBetween(@Param("status") OrderStatus status,
                              @Param("from") LocalDateTime from,
                              @Param("to") LocalDateTime to);
}