package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.RiderLocationRequest;
import com.tomato_live.backend.dto.RiderLocationResponse;
import com.tomato_live.backend.events.RiderLocationUpdatedEvent;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.RiderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RiderLocationService {

    public static final String RIDERS_GEO_KEY = "tomato:riders:geo";
    public static final double MIN_LATITUDE = -85.05112878;
    public static final double MAX_LATITUDE = 85.05112878;
    public static final double MIN_LONGITUDE = -180.0;
    public static final double MAX_LONGITUDE = 180.0;

    /**
     * Atomically updates GEO index, presence key (with TTL), and latest location hash (with TTL).
     * Never applies a TTL to the shared GEO index key.
     *
     * KEYS[1] = tomato:riders:geo
     * KEYS[2] = tomato:rider:{riderId}:presence
     * KEYS[3] = tomato:rider:{riderId}:location
     *
     * ARGV[1] = riderId (UUID string)
     * ARGV[2] = longitude (Redis GEOADD requires longitude FIRST)
     * ARGV[3] = latitude  (Redis GEOADD requires latitude SECOND)
     * ARGV[4] = server-generated ISO-8601 updatedAt timestamp
     * ARGV[5] = TTL in seconds
     */
    private static final DefaultRedisScript<Long> UPDATE_LOCATION_SCRIPT = new DefaultRedisScript<>(
            """
            redis.call('GEOADD', KEYS[1], ARGV[2], ARGV[3], ARGV[1])
            redis.call('SET', KEYS[2], ARGV[4], 'EX', ARGV[5])
            redis.call('HSET', KEYS[3], 'lat', ARGV[3], 'lng', ARGV[2], 'updatedAt', ARGV[4])
            redis.call('EXPIRE', KEYS[3], ARGV[5])
            return 1
            """,
            Long.class
    );

    private final RiderRepository riderRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final long presenceTtlSeconds;

    public RiderLocationService(
            RiderRepository riderRepository,
            StringRedisTemplate stringRedisTemplate,
            ApplicationEventPublisher eventPublisher,
            @Value("${app.rider.presence-ttl-seconds:60}") long presenceTtlSeconds
    ) {
        if (presenceTtlSeconds <= 0) {
            throw new IllegalArgumentException("app.rider.presence-ttl-seconds must be positive");
        }
        this.riderRepository = riderRepository;
        this.stringRedisTemplate = stringRedisTemplate;
        this.eventPublisher = eventPublisher;
        this.presenceTtlSeconds = presenceTtlSeconds;
    }

    public RiderLocationResponse updateLocation(UUID riderId, RiderLocationRequest request, User currentUser) {
        if (currentUser == null || currentUser.getRole() != UserRole.RIDER) {
            throw new ForbiddenException("Only RIDER accounts can update rider location");
        }
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }

        double lat = validateCoordinate(request.lat(), MIN_LATITUDE, MAX_LATITUDE, "lat");
        double lng = validateCoordinate(request.lng(), MIN_LONGITUDE, MAX_LONGITUDE, "lng");

        // Verify rider profile, ownership, enabled account, and active profile in a short read-only DB call.
        // No PostgreSQL transaction is held open during the Redis network call.
        // Delivery capacity is intentionally NOT checked here; full-capacity riders still need live tracking.
        verifyRiderAccess(riderId, currentUser);

        Instant updatedAt = Instant.now();
        String riderIdStr = riderId.toString();
        String presenceKey = presenceKey(riderIdStr);
        String locationKey = locationKey(riderIdStr);

        try {
            stringRedisTemplate.execute(
                    UPDATE_LOCATION_SCRIPT,
                    List.of(RIDERS_GEO_KEY, presenceKey, locationKey),
                    riderIdStr,
                    Double.toString(lng),
                    Double.toString(lat),
                    updatedAt.toString(),
                    Long.toString(presenceTtlSeconds)
            );
        } catch (DataAccessException ex) {
            throw new RedisUnavailableException("Location service is temporarily unavailable");
        }

        // Notify live tracking listeners after successful Redis write; never fail the HTTP 200 ping
        try {
            eventPublisher.publishEvent(new RiderLocationUpdatedEvent(riderId, lat, lng, updatedAt));
        } catch (Exception ignored) {
        }

        return new RiderLocationResponse(riderId, lat, lng, updatedAt);
    }

    @Transactional(readOnly = true)
    protected void verifyRiderAccess(UUID riderId, User currentUser) {
        Rider rider = riderRepository.findByIdWithUser(riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider profile not found"));

        if (!rider.getUser().getId().equals(currentUser.getId())) {
            throw new ForbiddenException("You cannot update another rider's location");
        }
        if (!rider.getUser().isEnabled()) {
            throw new ForbiddenException("Rider account is disabled");
        }
        if (!rider.isActive()) {
            throw new ForbiddenException("Rider profile is inactive");
        }
    }

    private double validateCoordinate(Double value, double min, double max, String fieldName) {
        if (value == null || !Double.isFinite(value)) {
            throw new IllegalArgumentException(fieldName + " is required and must be a finite number");
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(fieldName + " must be between " + min + " and " + max);
        }
        return value;
    }

    public static String presenceKey(String riderId) {
        return "tomato:rider:" + riderId + ":presence";
    }

    public static String locationKey(String riderId) {
        return "tomato:rider:" + riderId + ":location";
    }

    public static class ForbiddenException extends RuntimeException {
        public ForbiddenException(String message) {
            super(message);
        }
    }

    public static class ResourceNotFoundException extends RuntimeException {
        public ResourceNotFoundException(String message) {
            super(message);
        }
    }

    public static class RedisUnavailableException extends RuntimeException {
        public RedisUnavailableException(String message) {
            super(message);
        }
    }
}
