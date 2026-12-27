package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.OrderResponse;
import com.tomato_live.backend.dto.UpdateOrderStatusRequest;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.models.PaymentStatus;
import com.tomato_live.backend.models.Restaurant;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.MenuItemRepository;
import com.tomato_live.backend.repositories.OrderItemRepository;
import com.tomato_live.backend.repositories.OrderRepository;
import com.tomato_live.backend.repositories.RestaurantRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import com.tomato_live.backend.services.OrderService.ForbiddenException;
import com.tomato_live.backend.services.OrderService.InvalidTransitionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderLifecycleTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private RestaurantRepository restaurantRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private RiderRepository riderRepository;
    @Mock private DispatchOfferRepository dispatchOfferRepository;
    @Mock private DispatchService dispatchService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private PlatformTransactionManager transactionManager;

    private OrderService orderService;

    private User customer;
    private User restaurantOwner;
    private User otherRestaurantOwner;
    private User riderUser;
    private User otherRiderUser;
    private User admin;
    private Restaurant restaurant;
    private Rider rider;

    @BeforeEach
    void setUp() {
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        lenient().when(orderItemRepository.findByOrderId(any())).thenReturn(List.of());
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(riderRepository.save(any(Rider.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService = new OrderService(
                orderRepository,
                orderItemRepository,
                restaurantRepository,
                menuItemRepository,
                riderRepository,
                dispatchOfferRepository,
                dispatchService,
                eventPublisher,
                transactionManager
        );

        customer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        restaurantOwner = User.builder().id(UUID.randomUUID()).role(UserRole.RESTAURANT).enabled(true).build();
        otherRestaurantOwner = User.builder().id(UUID.randomUUID()).role(UserRole.RESTAURANT).enabled(true).build();
        riderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        otherRiderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        admin = User.builder().id(UUID.randomUUID()).role(UserRole.ADMIN).enabled(true).build();

        restaurant = new Restaurant();
        restaurant.setId(UUID.randomUUID());
        restaurant.setUser(restaurantOwner);
        restaurant.setActive(true);

        rider = Rider.builder()
                .id(UUID.randomUUID())
                .user(riderUser)
                .capacity(2)
                .activeOrders(1)
                .active(true)
                .build();
    }

    private Order orderInStatus(OrderStatus status, PaymentStatus paymentStatus, Rider assignedRider) {
        return Order.builder()
                .id(UUID.randomUUID())
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(assignedRider)
                .status(status)
                .paymentStatus(paymentStatus)
                .dispatchStatus(DispatchStatus.NOT_STARTED)
                .total(new BigDecimal("300.00"))
                .build();
    }

    @Test
    void unpaidOrderCannotBeAccepted() {
        Order order = orderInStatus(OrderStatus.PLACED, PaymentStatus.PENDING, null);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        assertThrows(InvalidTransitionException.class, () ->
                orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), restaurantOwner));
        assertEquals(OrderStatus.PLACED, order.getStatus());
    }

    @Test
    void paidOrderCanBeAcceptedAndMarkedReadyByOwningRestaurant() {
        Order order = orderInStatus(OrderStatus.PLACED, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        OrderResponse accepted = orderService.updateOrderStatus(
                order.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), restaurantOwner);
        assertEquals(OrderStatus.ACCEPTED, accepted.status());

        OrderResponse ready = orderService.updateOrderStatus(
                order.getId(), new UpdateOrderStatusRequest(OrderStatus.READY), restaurantOwner);
        assertEquals(OrderStatus.READY, ready.status());
        assertEquals(DispatchStatus.SEARCHING, ready.dispatchStatus());
        assertNotNull(order.getReadyAt());
        assertNull(order.getAssignedRider());
        verify(dispatchService).recordOrderReadyOutbox(order);
    }

    @Test
    void anotherRestaurantAndCustomerCannotAcceptOrder() {
        Order order = orderInStatus(OrderStatus.PLACED, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), otherRestaurantOwner));
        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), customer));
    }

    @Test
    void unassignedRiderCannotPickUpOrder() {
        Order orderNoRider = orderInStatus(OrderStatus.READY, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(orderNoRider.getId())).thenReturn(Optional.of(orderNoRider));

        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(orderNoRider.getId(), new UpdateOrderStatusRequest(OrderStatus.PICKED_UP), riderUser));

        Order orderOtherRider = orderInStatus(OrderStatus.READY, PaymentStatus.PAID, rider);
        when(orderRepository.findByIdForUpdate(orderOtherRider.getId())).thenReturn(Optional.of(orderOtherRider));

        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(orderOtherRider.getId(), new UpdateOrderStatusRequest(OrderStatus.PICKED_UP), otherRiderUser));
    }

    @Test
    void assignedRiderCanPickUpAndDeliverAndReleaseCapacityOnce() {
        Order order = orderInStatus(OrderStatus.READY, PaymentStatus.PAID, rider);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(riderRepository.findOwnerUserIdById(rider.getId())).thenReturn(Optional.of(riderUser.getId()));

        OrderResponse pickedUp = orderService.updateOrderStatus(
                order.getId(), new UpdateOrderStatusRequest(OrderStatus.PICKED_UP), riderUser);
        assertEquals(OrderStatus.PICKED_UP, pickedUp.status());
        assertNotNull(order.getPickedUpAt());
        assertEquals(1, rider.getActiveOrders());

        OrderResponse delivered = orderService.updateOrderStatus(
                order.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), riderUser);
        assertEquals(OrderStatus.DELIVERED, delivered.status());
        assertNotNull(order.getDeliveredAt());
        assertEquals(0, rider.getActiveOrders());

        // Repeated transition fails and does not decrement activeOrders again
        assertThrows(InvalidTransitionException.class, () ->
                orderService.updateOrderStatus(order.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), riderUser));
        assertEquals(0, rider.getActiveOrders());
    }

    @Test
    void invalidAndTerminalTransitionsAreRejected() {
        Order placed = orderInStatus(OrderStatus.PLACED, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(placed.getId())).thenReturn(Optional.of(placed));
        assertThrows(InvalidTransitionException.class, () ->
                orderService.updateOrderStatus(placed.getId(), new UpdateOrderStatusRequest(OrderStatus.DELIVERED), restaurantOwner));
        assertThrows(InvalidTransitionException.class, () ->
                orderService.updateOrderStatus(placed.getId(), new UpdateOrderStatusRequest(OrderStatus.PLACED), restaurantOwner));

        Order cancelled = orderInStatus(OrderStatus.CANCELLED, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(cancelled.getId())).thenReturn(Optional.of(cancelled));
        assertThrows(InvalidTransitionException.class, () ->
                orderService.updateOrderStatus(cancelled.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), admin));
    }

    @Test
    void cancellationPolicyCancelsOffersReleasesRiderAndDoesNotRefund() {
        Order placed = orderInStatus(OrderStatus.PLACED, PaymentStatus.PAID, null);
        DispatchOffer pendingOffer = DispatchOffer.builder()
                .id(UUID.randomUUID())
                .order(placed)
                .rider(rider)
                .status(OfferStatus.PENDING)
                .build();
        when(orderRepository.findByIdForUpdate(placed.getId())).thenReturn(Optional.of(placed));
        when(dispatchOfferRepository.findByOrderIdAndStatus(placed.getId(), OfferStatus.PENDING))
                .thenReturn(List.of(pendingOffer));

        OrderResponse cancelledByCustomer = orderService.updateOrderStatus(
                placed.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), customer);
        assertEquals(OrderStatus.CANCELLED, cancelledByCustomer.status());
        assertEquals(PaymentStatus.PAID, cancelledByCustomer.paymentStatus());
        assertEquals(OfferStatus.CANCELLED, pendingOffer.getStatus());

        Order accepted = orderInStatus(OrderStatus.ACCEPTED, PaymentStatus.PAID, null);
        when(orderRepository.findByIdForUpdate(accepted.getId())).thenReturn(Optional.of(accepted));
        when(dispatchOfferRepository.findByOrderIdAndStatus(accepted.getId(), OfferStatus.PENDING))
                .thenReturn(List.of());
        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(accepted.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), customer));
        assertEquals(OrderStatus.CANCELLED, orderService.updateOrderStatus(
                accepted.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), restaurantOwner).status());

        Order ready = orderInStatus(OrderStatus.READY, PaymentStatus.PAID, rider);
        when(orderRepository.findByIdForUpdate(ready.getId())).thenReturn(Optional.of(ready));
        when(riderRepository.findByIdForUpdate(rider.getId())).thenReturn(Optional.of(rider));
        when(dispatchOfferRepository.findByOrderIdAndStatus(ready.getId(), OfferStatus.PENDING))
                .thenReturn(List.of());
        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(ready.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), restaurantOwner));
        assertEquals(OrderStatus.CANCELLED, orderService.updateOrderStatus(
                ready.getId(), new UpdateOrderStatusRequest(OrderStatus.CANCELLED), admin).status());
        assertEquals(0, rider.getActiveOrders());
        assertEquals(PaymentStatus.PAID, ready.getPaymentStatus());
    }

    @Test
    void concurrentDuplicateTransitionsAllowExactlyOneSuccess() throws Exception {
        Order order = orderInStatus(OrderStatus.PLACED, PaymentStatus.PAID, null);
        Object rowLock = new Object();
        when(orderRepository.findByIdForUpdate(order.getId())).thenAnswer(inv -> {
            synchronized (rowLock) {
                return Optional.of(order);
            }
        });

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    synchronized (rowLock) {
                        orderService.updateOrderStatus(
                                order.getId(),
                                new UpdateOrderStatusRequest(OrderStatus.ACCEPTED),
                                restaurantOwner
                        );
                    }
                    successes.incrementAndGet();
                } catch (InvalidTransitionException e) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        done.await();
        pool.shutdown();

        assertEquals(1, successes.get());
        assertEquals(threads - 1, conflicts.get());
    }

    @Test
    void missingStatusReturnsBadRequestException() {
        assertThrows(IllegalArgumentException.class, () ->
                orderService.updateOrderStatus(UUID.randomUUID(), new UpdateOrderStatusRequest(null), restaurantOwner));
        assertThrows(IllegalArgumentException.class, () ->
                orderService.updateOrderStatus(UUID.randomUUID(), null, restaurantOwner));
    }

    @Test
    void unauthorizedCallerCannotLearnTerminalOrderStatus() {
        User unrelatedCustomer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        Order delivered = orderInStatus(OrderStatus.DELIVERED, PaymentStatus.PAID, rider);
        Order cancelled = orderInStatus(OrderStatus.CANCELLED, PaymentStatus.PENDING, null);
        when(orderRepository.findByIdForUpdate(delivered.getId())).thenReturn(Optional.of(delivered));
        when(orderRepository.findByIdForUpdate(cancelled.getId())).thenReturn(Optional.of(cancelled));

        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(delivered.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), unrelatedCustomer));
        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(cancelled.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), otherRestaurantOwner));
        assertThrows(ForbiddenException.class, () ->
                orderService.updateOrderStatus(delivered.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED), otherRiderUser));
    }
}
