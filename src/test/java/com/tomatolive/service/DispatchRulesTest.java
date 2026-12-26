package com.tomatolive.service;

import com.tomatolive.entity.Order;
import com.tomatolive.entity.OrderStatus;
import com.tomatolive.entity.Rider;
import com.tomatolive.repository.OrderRepository;
import com.tomatolive.repository.RiderRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispatchRulesTest {

    private final RiderRepository riders = mock(RiderRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final RiderService riderService =
            new RiderService(riders, orders, mock(TrackingService.class));
    private final OrderService orderService = new OrderService(
            orders, riderService, mock(DispatchEventProducer.class));

    private Rider rider(long id, double latitude, int active, int secondsAgo) {
        Rider rider = new Rider();
        rider.setId(id);
        rider.setLatitude(latitude);
        rider.setLongitude(77.0);
        rider.setCapacity(2);
        rider.setActiveOrders(active);
        rider.setLastSeenAt(LocalDateTime.now().minusSeconds(secondsAgo));
        return rider;
    }

    private Order order() {
        Order order = new Order();
        order.setLatitude(12.0);
        order.setLongitude(77.0);
        return order;
    }

    @Test
    void picksNearestOnlineRiderWithSpareCapacity() {
        when(riders.findByAvailableTrue()).thenReturn(List.of(
                rider(1, 12.001, 0, 120),  // offline
                rider(2, 12.002, 2, 0),    // full
                rider(3, 12.030, 0, 0),    // farther
                rider(4, 12.010, 0, 0)));  // expected

        assertEquals(4L, riderService.findNearestAvailableRider(order()).getId());
    }

    @Test
    void ignoresRidersOutsideTheRadius() {
        when(riders.findByAvailableTrue())
                .thenReturn(List.of(rider(1, 13.0, 0, 0)));

        assertThrows(IllegalStateException.class,
                () -> riderService.findNearestAvailableRider(order()));
    }

    @Test
    void unpaidOrderCannotBeAccepted() {
        Order order = order();
        order.setStatus(OrderStatus.PLACED);
        order.setPaymentStatus("PENDING");
        when(orders.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        assertThrows(IllegalStateException.class,
                () -> orderService.markOrderPreparing(1L));
    }

    @Test
    void deliveredOrderCannotBeCancelled() {
        Order order = order();
        order.setStatus(OrderStatus.DELIVERED);
        when(orders.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        assertThrows(IllegalStateException.class,
                () -> orderService.cancelOrder(1L));
    }

    @Test
    void repeatedIdempotencyKeyReturnsTheSameOrder() {
        Order existing = order();
        when(orders.findByIdempotencyKey("key")).thenReturn(Optional.of(existing));

        assertSame(existing, orderService.createOrder(order(), "key"));
        verify(orders, never()).save(any());
    }
}
