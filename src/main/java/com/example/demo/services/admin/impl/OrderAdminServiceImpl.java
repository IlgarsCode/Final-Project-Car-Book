package com.example.demo.services.admin.impl;

import com.example.demo.dto.order.*;
import com.example.demo.model.Order;
import com.example.demo.model.OrderStatus;
import com.example.demo.model.User;
import com.example.demo.repository.OrderItemRepository;
import com.example.demo.repository.OrderRepository;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.model.PaymentStatus;
import com.example.demo.services.AvailabilityService;
import com.example.demo.services.EmailService;
import com.example.demo.services.admin.OrderAdminService;
import com.example.demo.util.AfterCommit;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrderAdminServiceImpl implements OrderAdminService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;

    private final EmailService emailService;
    private final AvailabilityService availabilityService;
    private final PaymentRepository paymentRepository;

    @Override
    public Page<OrderDashboardDto> getPage(OrderAdminFilterDto filter, int page, int size) {

        final OrderAdminFilterDto f = (filter == null) ? new OrderAdminFilterDto() : filter;

        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 5), 50);

        Specification<Order> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();

            Join<Order, User> u = root.join("user");

            if (f.getStatus() != null) {
                predicates.add(cb.equal(root.get("status"), f.getStatus()));
            }

            if (f.getFrom() != null) {
                LocalDateTime fromDt = f.getFrom().atStartOfDay();
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromDt));
            }

            if (f.getTo() != null) {
                LocalDateTime toDt = f.getTo().atTime(LocalTime.MAX);
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), toDt));
            }

            if (f.getQ() != null && !f.getQ().isBlank()) {
                String like = "%" + f.getQ().toLowerCase().trim() + "%";
                predicates.add(
                        cb.or(
                                cb.like(cb.lower(u.get("email")), like),
                                cb.like(cb.lower(root.get("pickupLocation")), like),
                                cb.like(cb.lower(root.get("dropoffLocation")), like)
                        )
                );
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        var pageable = PageRequest.of(p, s, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Order> orderPage = orderRepository.findAll(spec, pageable);

        List<Long> orderIds = orderPage.getContent().stream().map(Order::getId).toList();
        Map<Long, Long> countMap = orderIds.isEmpty()
                ? Map.of()
                : orderItemRepository.countItemsByOrderIds(orderIds).stream()
                .collect(Collectors.toMap(OrderItemRepository.OrderCountView::getOrderId,
                        OrderItemRepository.OrderCountView::getCnt));

        return orderPage.map(o -> toDashboardDto(o, countMap.getOrDefault(o.getId(), 0L)));
    }

    @Override
    public OrderDetailDashboardDto getDetail(Long orderId) {
        Order o = orderRepository.findWithItemsById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order tapılmadı"));

        OrderDetailDashboardDto dto = new OrderDetailDashboardDto();
        dto.setId(o.getId());
        dto.setStatus(o.getStatus());
        dto.setUserEmail(o.getUser().getEmail());

        dto.setPickupLocation(o.getPickupLocation());
        dto.setDropoffLocation(o.getDropoffLocation());
        dto.setPickupDate(o.getPickupDate());
        dto.setDropoffDate(o.getDropoffDate());
        dto.setPickupTime(o.getPickupTime());
        dto.setRentalDays(o.getRentalDays());

        dto.setTotalAmount(o.getTotalAmount());
        dto.setCreatedAt(o.getCreatedAt());

        dto.setItems(
                o.getItems().stream().map(oi -> {
                    OrderItemDashboardDto x = new OrderItemDashboardDto();
                    x.setId(oi.getId());
                    x.setCarId(oi.getCar().getId());
                    x.setCarTitleSnapshot(oi.getCarTitleSnapshot());
                    x.setCarImageUrlSnapshot(oi.getCarImageUrlSnapshot());
                    x.setRateType(oi.getRateType());
                    x.setUnitPriceSnapshot(oi.getUnitPriceSnapshot());
                    x.setFuelSurchargePerHourSnapshot(oi.getFuelSurchargePerHourSnapshot());
                    x.setUnitCountSnapshot(oi.getUnitCountSnapshot());
                    x.setQuantity(oi.getQuantity());
                    x.setLineTotal(oi.getLineTotal());
                    return x;
                }).toList()
        );

        return dto;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateStatus(Long orderId, OrderStatus status) {
        if (status == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Status boş ola bilməz");

        // Same order-row lock as payment finalization: the two serialize, and whichever commits first wins.
        // Lock order: order row first, then (on re-activation) car rows. Checkout never locks order rows.
        Order o = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order tapılmadı"));

        OrderStatus old = o.getStatus();

        if (old == status) return;

        // Re-activating an order (CANCELED/COMPLETED -> a car-blocking status) creates a new reservation,
        // so it goes through the same lock + overlap re-check as checkout.
        boolean reactivates = (old == null || !old.blocksCar()) && status.blocksCar();
        if (reactivates) {
            List<Long> carIds = o.getItems().stream()
                    .map(oi -> oi.getCar().getId())
                    .toList();
            availabilityService.lockCarsAndAssertAvailable(carIds, o.getPickupDate(), o.getDropoffDate(), o.getId());
        }

        o.setStatus(status);
        orderRepository.save(o);

        AfterCommit.run(() -> emailService.sendOrderStatusChanged(o, old));
    }

    @Override
    @Transactional
    public void hardDelete(Long orderId) {
        if (!orderRepository.existsById(orderId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order tapılmadı");
        }
        // A successful payment is a financial record: such an order is canceled, not deleted.
        if (paymentRepository.existsByOrder_IdAndStatus(orderId, PaymentStatus.SUCCEEDED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Uğurlu ödənişi olan sifariş silinə bilməz. Statusunu CANCELED edin.");
        }
        paymentRepository.deleteByOrder_Id(orderId);   // failed / abandoned payment attempts
        orderRepository.deleteById(orderId);
    }

    private OrderDashboardDto toDashboardDto(Order o, long itemCount) {
        OrderDashboardDto dto = new OrderDashboardDto();
        dto.setId(o.getId());
        dto.setStatus(o.getStatus());
        dto.setUserEmail(o.getUser().getEmail());
        dto.setPickupLocation(o.getPickupLocation());
        dto.setDropoffLocation(o.getDropoffLocation());
        dto.setPickupDate(o.getPickupDate());
        dto.setDropoffDate(o.getDropoffDate());
        dto.setRentalDays(o.getRentalDays());
        dto.setTotalAmount(o.getTotalAmount());
        dto.setCreatedAt(o.getCreatedAt());
        dto.setItemCount(itemCount);
        return dto;
    }
}
