package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.CreateOrderRequest;
import com.tomato_live.backend.dto.CreateOrderRequest.OrderItemInput;
import com.tomato_live.backend.dto.OrderResponse;
import com.tomato_live.backend.dto.UpdateOrderStatusRequest;
import com.tomato_live.backend.events.OrderStatusChangedEvent;
import com.tomato_live.backend.models.DispatchOffer;
import com.tomato_live.backend.models.DispatchStatus;
import com.tomato_live.backend.models.MenuItem;
import com.tomato_live.backend.models.OfferStatus;
import com.tomato_live.backend.models.Order;
import com.tomato_live.backend.models.OrderItem;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private static final int MAX_ITEM_QUANTITY = 100;
    private static final int MAX_DELIVERY_ADDRESS_LENGTH = 255;
    private static final BigDecimal MAX_ORDER_TOTAL = new BigDecimal("9999999999.99");

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderRepository riderRepository;
    private final DispatchOfferRepository dispatchOfferRepository;
    private final DispatchService dispatchService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            RiderRepository riderRepository,
            DispatchOfferRepository dispatchOfferRepository,
            DispatchService dispatchService,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager
    ) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderRepository = riderRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
        this.dispatchService = dispatchService;
        this.eventPublisher = eventPublisher;

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public CreateOrderResult createOrder(User customer, String rawIdempotencyKey, CreateOrderRequest request) {
        if (customer == null || customer.getRole() != UserRole.CUSTOMER) {
            throw new ForbiddenException("Only CUSTOMER accounts can place orders");
        }

        String idempotencyKey = validateIdempotencyKey(rawIdempotencyKey);
        Map<UUID, Integer> normalizedItems = validateAndNormalizeRequest(request);
        String deliveryAddress = request.deliveryAddress().trim();
        double deliveryLat = request.deliveryLatitude();
        double deliveryLng = request.deliveryLongitude();
        String requestHash = computeRequestHash(
                request.restaurantId(),
                normalizedItems,
                deliveryAddress,
                deliveryLat,
                deliveryLng
        );

        OrderResponse existing = findExistingForIdempotency(customer.getId(), idempotencyKey, requestHash);
        if (existing != null) {
            return new CreateOrderResult(existing, false);
        }

        try {
            OrderResponse created = writeTx.execute(status -> persistNewOrder(
                    customer,
                    request.restaurantId(),
                    normalizedItems,
                    deliveryAddress,
                    deliveryLat,
                    deliveryLng,
                    idempotencyKey,
                    requestHash
            ));
            return new CreateOrderResult(created, true);
        } catch (DataIntegrityViolationException ex) {
            // Conflict recovery runs in a fresh read-only transaction outside the failed write transaction
            OrderResponse recovered = findExistingForIdempotency(customer.getId(), idempotencyKey, requestHash);
            if (recovered != null) {
                return new CreateOrderResult(recovered, false);
            }
            throw ex;
        }
    }

    public OrderResponse getOrderById(UUID orderId, User currentUser) {
        if (currentUser == null) {
            throw new ForbiddenException("Authentication required");
        }

        return readTx.execute(status -> {
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

            if (!canAccessOrder(order, currentUser)) {
                throw new ForbiddenException("You do not have permission to view this order");
            }

            List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
            return OrderResponse.from(order, items);
        });
    }

    public OrderResponse updateOrderStatus(UUID orderId, UpdateOrderStatusRequest request, User currentUser) {
        if (currentUser == null) {
            throw new ForbiddenException("Authentication required");
        }
        if (request == null || request.status() == null) {
            throw new IllegalArgumentException("status is required");
        }

        OrderStatus targetStatus = request.status();

        return writeTx.execute(status -> {
            // 1-2. Acquire PostgreSQL pessimistic write lock on the order
            Order order = orderRepository.findByIdForUpdate(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

            // 3. Verify resource ownership and authorization BEFORE checking state
            //    so unauthorized callers cannot infer terminal/current order status
            if (!canAccessOrder(order, currentUser)) {
                throw new ForbiddenException("You do not have permission to update this order");
            }

            // 4. Validate current order state
            OrderStatus currentStatus = order.getStatus();

            if (currentStatus == OrderStatus.DELIVERED || currentStatus == OrderStatus.CANCELLED) {
                throw new InvalidTransitionException("Order is in terminal state: " + currentStatus);
            }
            if (currentStatus == targetStatus) {
                throw new InvalidTransitionException("Order is already in status: " + currentStatus);
            }

            // 5-6. Validate requested transition and apply transactionally
            Instant now = Instant.now();

            switch (targetStatus) {
                case ACCEPTED -> handleAccept(order, currentStatus, currentUser);
                case READY -> handleReady(order, currentStatus, currentUser, now);
                case PICKED_UP -> handlePickedUp(order, currentStatus, currentUser, now);
                case DELIVERED -> handleDelivered(order, currentStatus, currentUser, now);
                case CANCELLED -> handleCancel(order, currentStatus, currentUser, now);
                default -> throw new InvalidTransitionException(
                        "Transition from " + currentStatus + " to " + targetStatus + " is not allowed"
                );
            }

            Order saved = orderRepository.save(order);
            eventPublisher.publishEvent(new OrderStatusChangedEvent(saved.getId(), saved.getStatus(), now));
            List<OrderItem> items = orderItemRepository.findByOrderId(saved.getId());
            return OrderResponse.from(saved, items);
        });
    }

    private void handleAccept(Order order, OrderStatus currentStatus, User currentUser) {
        if (currentStatus != OrderStatus.PLACED) {
            throw new InvalidTransitionException("Cannot transition from " + currentStatus + " to ACCEPTED");
        }
        requireOwningRestaurant(order, currentUser, "Only the owning restaurant can accept this order");
        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            throw new InvalidTransitionException("Order cannot be accepted before payment is PAID");
        }
        order.setStatus(OrderStatus.ACCEPTED);
    }

    private void handleReady(Order order, OrderStatus currentStatus, User currentUser, Instant now) {
        if (currentStatus != OrderStatus.ACCEPTED) {
            throw new InvalidTransitionException("Cannot transition from " + currentStatus + " to READY");
        }
        requireOwningRestaurant(order, currentUser, "Only the owning restaurant can mark this order READY");
        order.setStatus(OrderStatus.READY);
        order.setReadyAt(now);
        order.setDispatchStatus(DispatchStatus.SEARCHING);
        // Atomically persist durable outbox event + generation bump in the same PostgreSQL transaction as READY
        dispatchService.recordOrderReadyOutbox(order);
    }

    private void handlePickedUp(Order order, OrderStatus currentStatus, User currentUser, Instant now) {
        if (currentStatus != OrderStatus.READY) {
            throw new InvalidTransitionException("Cannot transition from " + currentStatus + " to PICKED_UP");
        }
        if (currentUser.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only the assigned rider can mark this order PICKED_UP");
        }
        if (order.getAssignedRider() == null) {
            throw new InvalidTransitionException("No rider is assigned to this order");
        }
        if (!isAssignedRiderOwner(order, currentUser.getId())) {
            throw new ForbiddenException("Only the assigned rider can mark this order PICKED_UP");
        }
        order.setStatus(OrderStatus.PICKED_UP);
        order.setPickedUpAt(now);
    }

    private void handleDelivered(Order order, OrderStatus currentStatus, User currentUser, Instant now) {
        if (currentStatus != OrderStatus.PICKED_UP) {
            throw new InvalidTransitionException("Cannot transition from " + currentStatus + " to DELIVERED");
        }
        if (currentUser.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only the assigned rider can mark this order DELIVERED");
        }
        if (order.getAssignedRider() == null) {
            throw new InvalidTransitionException("No rider is assigned to this order");
        }

        // Consistent Order -> Rider lock order: acquire Rider lock ONCE before reading mutable
        // Rider state, then verify ownership and release capacity on that locked entity.
        UUID riderId = order.getAssignedRider().getId();
        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Assigned rider not found"));
        if (!rider.getUser().getId().equals(currentUser.getId())) {
            throw new ForbiddenException("Only the assigned rider can mark this order DELIVERED");
        }

        if (rider.getActiveOrders() > 0) {
            rider.setActiveOrders(rider.getActiveOrders() - 1);
            riderRepository.save(rider);
        }
        order.setStatus(OrderStatus.DELIVERED);
        order.setDeliveredAt(now);
    }

    private void handleCancel(Order order, OrderStatus currentStatus, User currentUser, Instant now) {
        UserRole role = currentUser.getRole();
        UUID userId = currentUser.getId();

        boolean allowed = switch (currentStatus) {
            case PLACED -> role == UserRole.ADMIN
                    || order.getCustomer().getId().equals(userId)
                    || order.getRestaurant().getUser().getId().equals(userId);
            case ACCEPTED -> role == UserRole.ADMIN
                    || order.getRestaurant().getUser().getId().equals(userId);
            case READY -> role == UserRole.ADMIN;
            default -> throw new InvalidTransitionException("Cannot cancel order in status: " + currentStatus);
        };

        if (!allowed) {
            throw new ForbiddenException("You do not have permission to cancel this order in status: " + currentStatus);
        }

        List<DispatchOffer> pendingOffers = dispatchOfferRepository
                .findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
        for (DispatchOffer offer : pendingOffers) {
            offer.setStatus(OfferStatus.CANCELLED);
            offer.setRespondedAt(now);
        }
        if (!pendingOffers.isEmpty()) {
            dispatchOfferRepository.saveAll(pendingOffers);
        }

        if (order.getAssignedRider() != null) {
            releaseAssignedRiderCapacity(order);
        }

        // Preserve paymentStatus as-is; never set REFUNDED without a real refund workflow
        order.setStatus(OrderStatus.CANCELLED);
        order.setDispatchStatus(DispatchStatus.CANCELLED);
        order.setDispatchGeneration(order.getDispatchGeneration() + 1); // invalidate any obsolete retries
    }

    private void requireOwningRestaurant(Order order, User currentUser, String message) {
        if (currentUser.getRole() != UserRole.RESTAURANT
                || !order.getRestaurant().getUser().getId().equals(currentUser.getId())) {
            throw new ForbiddenException(message);
        }
    }

    private void releaseAssignedRiderCapacity(Order order) {
        UUID riderId = order.getAssignedRider().getId();
        Rider rider = riderRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Assigned rider not found"));
        if (rider.getActiveOrders() > 0) {
            rider.setActiveOrders(rider.getActiveOrders() - 1);
            riderRepository.save(rider);
        }
    }

    private OrderResponse persistNewOrder(
            User customer,
            UUID restaurantId,
            Map<UUID, Integer> normalizedItems,
            String deliveryAddress,
            double deliveryLat,
            double deliveryLng,
            String idempotencyKey,
            String requestHash
    ) {
        Restaurant restaurant = restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found"));
        if (!restaurant.isActive()) {
            throw new IllegalArgumentException("Restaurant is currently inactive");
        }

        List<MenuItem> fetchedItems = menuItemRepository.findAllById(normalizedItems.keySet());
        Map<UUID, MenuItem> menuItemsById = fetchedItems.stream()
                .collect(Collectors.toMap(MenuItem::getId, Function.identity()));

        if (menuItemsById.size() != normalizedItems.size()) {
            throw new IllegalArgumentException("One or more menu items do not exist");
        }

        BigDecimal total = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<OrderItem> orderItems = new ArrayList<>(normalizedItems.size());

        for (Map.Entry<UUID, Integer> entry : normalizedItems.entrySet()) {
            MenuItem menuItem = menuItemsById.get(entry.getKey());
            int quantity = entry.getValue();

            if (!menuItem.getRestaurant().getId().equals(restaurant.getId())) {
                throw new IllegalArgumentException("Menu item does not belong to the selected restaurant: " + menuItem.getId());
            }
            if (!menuItem.isAvailable()) {
                throw new IllegalArgumentException("Menu item is currently unavailable: " + menuItem.getName());
            }

            BigDecimal lineTotal = menuItem.getPrice().multiply(BigDecimal.valueOf(quantity));
            total = total.add(lineTotal);

            orderItems.add(OrderItem.builder()
                    .menuItem(menuItem)
                    .itemName(menuItem.getName())
                    .quantity(quantity)
                    .unitPrice(menuItem.getPrice())
                    .build());
        }

        BigDecimal scaledTotal = total.setScale(2, RoundingMode.HALF_UP);
        if (scaledTotal.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Order total must be greater than zero");
        }
        if (scaledTotal.compareTo(MAX_ORDER_TOTAL) > 0) {
            throw new IllegalArgumentException("Order total exceeds maximum allowed precision (12,2)");
        }

        Order order = orderRepository.save(Order.builder()
                .customer(customer)
                .restaurant(restaurant)
                .assignedRider(null)
                .status(OrderStatus.PLACED)
                .paymentStatus(PaymentStatus.PENDING)
                .dispatchStatus(DispatchStatus.NOT_STARTED)
                .total(scaledTotal)
                .deliveryAddress(deliveryAddress)
                .deliveryLatitude(deliveryLat)
                .deliveryLongitude(deliveryLng)
                .idempotencyKey(idempotencyKey)
                .requestHash(requestHash)
                .build());

        for (OrderItem item : orderItems) {
            item.setOrder(order);
        }
        List<OrderItem> savedItems = orderItemRepository.saveAll(orderItems);

        return OrderResponse.from(order, savedItems);
    }

    private OrderResponse findExistingForIdempotency(UUID customerId, String idempotencyKey, String requestHash) {
        return readTx.execute(status -> {
            Order existing = orderRepository
                    .findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                    .orElse(null);

            if (existing == null) {
                return null;
            }
            if (!existing.getRequestHash().equals(requestHash)) {
                throw new IdempotencyConflictException(
                        "Idempotency-Key was already used with a different request payload"
                );
            }
            List<OrderItem> items = orderItemRepository.findByOrderId(existing.getId());
            return OrderResponse.from(existing, items);
        });
    }

    private boolean isAssignedRiderOwner(Order order, UUID userId) {
        if (order.getAssignedRider() == null) {
            return false;
        }
        // Scalar projection avoids loading a mutable Rider entity into Hibernate's L1 cache
        // before acquiring findByIdForUpdate(riderId), preventing stale optimistic-lock versions.
        return riderRepository.findOwnerUserIdById(order.getAssignedRider().getId())
                .map(userId::equals)
                .orElse(false);
    }

    private boolean canAccessOrder(Order order, User currentUser) {
        UserRole role = currentUser.getRole();
        UUID userId = currentUser.getId();

        return switch (role) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomer().getId().equals(userId);
            case RESTAURANT -> order.getRestaurant().getUser().getId().equals(userId);
            case RIDER -> isAssignedRiderOwner(order, userId);
        };
    }

    private String validateIdempotencyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        String key = rawKey.trim();
        if (key.length() > 255) {
            throw new IllegalArgumentException("Idempotency-Key must be at most 255 characters");
        }
        return key;
    }

    private Map<UUID, Integer> validateAndNormalizeRequest(CreateOrderRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        if (request.restaurantId() == null) {
            throw new IllegalArgumentException("restaurantId is required");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("items must not be empty");
        }
        if (request.deliveryAddress() == null || request.deliveryAddress().isBlank()) {
            throw new IllegalArgumentException("deliveryAddress is required");
        }
        if (request.deliveryAddress().trim().length() > MAX_DELIVERY_ADDRESS_LENGTH) {
            throw new IllegalArgumentException("deliveryAddress must be at most " + MAX_DELIVERY_ADDRESS_LENGTH + " characters");
        }
        if (request.deliveryLatitude() == null || !Double.isFinite(request.deliveryLatitude())
                || request.deliveryLatitude() < -90.0 || request.deliveryLatitude() > 90.0) {
            throw new IllegalArgumentException("deliveryLatitude must be between -90 and 90");
        }
        if (request.deliveryLongitude() == null || !Double.isFinite(request.deliveryLongitude())
                || request.deliveryLongitude() < -180.0 || request.deliveryLongitude() > 180.0) {
            throw new IllegalArgumentException("deliveryLongitude must be between -180 and 180");
        }

        // TreeMap sorts by menuItemId UUID for deterministic idempotency hashing
        Map<UUID, Integer> aggregated = new TreeMap<>();
        for (OrderItemInput input : request.items()) {
            if (input == null || input.menuItemId() == null) {
                throw new IllegalArgumentException("Each item must include menuItemId");
            }
            if (input.quantity() == null || input.quantity() <= 0) {
                throw new IllegalArgumentException("Each item quantity must be greater than 0");
            }
            if (input.quantity() > MAX_ITEM_QUANTITY) {
                throw new IllegalArgumentException("Item quantity must not exceed " + MAX_ITEM_QUANTITY);
            }
            try {
                int newTotal = aggregated.containsKey(input.menuItemId())
                        ? Math.addExact(aggregated.get(input.menuItemId()), input.quantity())
                        : input.quantity();
                if (newTotal > MAX_ITEM_QUANTITY) {
                    throw new IllegalArgumentException("Aggregated item quantity must not exceed " + MAX_ITEM_QUANTITY);
                }
                aggregated.put(input.menuItemId(), newTotal);
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("Item quantity overflow");
            }
        }
        return aggregated;
    }

    private String computeRequestHash(
            UUID restaurantId,
            Map<UUID, Integer> normalizedItems,
            String deliveryAddress,
            double deliveryLat,
            double deliveryLng
    ) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("restaurant=").append(restaurantId).append(';');
        canonical.append("address=").append(deliveryAddress).append(';');
        canonical.append("lat=").append(BigDecimal.valueOf(deliveryLat).stripTrailingZeros().toPlainString()).append(';');
        canonical.append("lng=").append(BigDecimal.valueOf(deliveryLng).stripTrailingZeros().toPlainString()).append(';');
        canonical.append("items=");
        for (Map.Entry<UUID, Integer> entry : normalizedItems.entrySet()) {
            canonical.append(entry.getKey()).append(':').append(entry.getValue()).append(',');
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Failed to compute request hash", e);
        }
    }

    public record CreateOrderResult(OrderResponse response, boolean created) {
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String message) {
            super(message);
        }
    }

    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }

    public static class ForbiddenException extends RuntimeException {
        public ForbiddenException(String message) {
            super(message);
        }
    }

    public static class InvalidTransitionException extends RuntimeException {
        public InvalidTransitionException(String message) {
            super(message);
        }
    }
}
