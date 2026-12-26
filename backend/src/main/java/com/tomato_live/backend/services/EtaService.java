package com.tomato_live.backend.services;

import com.tomato_live.backend.models.OrderStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

/**
 * Approximate ETA estimation service using the Haversine formula.
 * Configurable assumptions are project estimates, not routing-engine guarantees.
 * Designed for reuse by both M5 real-time tracking and future M7 AI support.
 */
@Service
public class EtaService {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    private final double riderSpeedKmph;
    private final double roadDistanceFactor;
    private final long preparationSeconds;
    private final long pickupBufferSeconds;

    public EtaService(
            @Value("${app.eta.rider-speed-kmph:20}") double riderSpeedKmph,
            @Value("${app.eta.road-distance-factor:1.3}") double roadDistanceFactor,
            @Value("${app.eta.preparation-seconds:900}") long preparationSeconds,
            @Value("${app.eta.pickup-buffer-seconds:120}") long pickupBufferSeconds
    ) {
        if (!Double.isFinite(riderSpeedKmph) || riderSpeedKmph <= 0) {
            throw new IllegalArgumentException("app.eta.rider-speed-kmph must be a positive finite number");
        }
        if (!Double.isFinite(roadDistanceFactor) || roadDistanceFactor <= 0) {
            throw new IllegalArgumentException("app.eta.road-distance-factor must be a positive finite number");
        }
        if (preparationSeconds < 0) {
            throw new IllegalArgumentException("app.eta.preparation-seconds must not be negative");
        }
        if (pickupBufferSeconds < 0) {
            throw new IllegalArgumentException("app.eta.pickup-buffer-seconds must not be negative");
        }
        this.riderSpeedKmph = riderSpeedKmph;
        this.roadDistanceFactor = roadDistanceFactor;
        this.preparationSeconds = preparationSeconds;
        this.pickupBufferSeconds = pickupBufferSeconds;
    }

    public double haversineDistanceKm(double lat1, double lng1, double lat2, double lng2) {
        if (!isValidCoord(lat1, lng1) || !isValidCoord(lat2, lng2)) {
            throw new IllegalArgumentException("Invalid coordinates for Haversine calculation");
        }
        if (lat1 == lat2 && lng1 == lng2) {
            return 0.0;
        }
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);

        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(rLat1) * Math.cos(rLat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
        return EARTH_RADIUS_KM * c;
    }

    public long estimateTravelSeconds(double lat1, double lng1, double lat2, double lng2) {
        double distanceKm = haversineDistanceKm(lat1, lng1, lat2, lng2);
        double adjustedKm = distanceKm * roadDistanceFactor;
        double seconds = (adjustedKm / riderSpeedKmph) * 3600.0;
        return Math.max(0L, Math.round(seconds));
    }

    public EtaResult calculateEta(
            OrderStatus status,
            Instant referenceTime,
            Double restaurantLat,
            Double restaurantLng,
            Double deliveryLat,
            Double deliveryLng,
            Double riderLat,
            Double riderLng,
            boolean riderOnline,
            Instant now
    ) {
        if (status == null || now == null) {
            return EtaResult.unavailable();
        }
        if (status == OrderStatus.DELIVERED) {
            return new EtaResult(0L, now);
        }
        if (status == OrderStatus.CANCELLED) {
            return EtaResult.unavailable();
        }
        if (!isValidCoord(restaurantLat, restaurantLng) || !isValidCoord(deliveryLat, deliveryLng)) {
            return EtaResult.unavailable();
        }

        return switch (status) {
            case PLACED -> {
                long travel = estimateTravelSeconds(restaurantLat, restaurantLng, deliveryLat, deliveryLng);
                long total = preparationSeconds + travel;
                yield new EtaResult(total, now.plusSeconds(total));
            }
            case ACCEPTED -> {
                long elapsed = referenceTime != null
                        ? Math.max(0L, Duration.between(referenceTime, now).getSeconds())
                        : 0L;
                long remainingPrep = Math.max(0L, preparationSeconds - elapsed);
                long travel = estimateTravelSeconds(restaurantLat, restaurantLng, deliveryLat, deliveryLng);
                long total = remainingPrep + travel;
                yield new EtaResult(total, now.plusSeconds(total));
            }
            case READY -> {
                if (!riderOnline || !isValidCoord(riderLat, riderLng)) {
                    yield EtaResult.unavailable();
                }
                long toRestaurant = estimateTravelSeconds(riderLat, riderLng, restaurantLat, restaurantLng);
                long toCustomer = estimateTravelSeconds(restaurantLat, restaurantLng, deliveryLat, deliveryLng);
                long total = toRestaurant + pickupBufferSeconds + toCustomer;
                yield new EtaResult(total, now.plusSeconds(total));
            }
            case PICKED_UP -> {
                if (!riderOnline || !isValidCoord(riderLat, riderLng)) {
                    yield EtaResult.unavailable();
                }
                long toCustomer = estimateTravelSeconds(riderLat, riderLng, deliveryLat, deliveryLng);
                yield new EtaResult(toCustomer, now.plusSeconds(toCustomer));
            }
            default -> EtaResult.unavailable();
        };
    }

    private boolean isValidCoord(Double lat, Double lng) {
        return lat != null && lng != null
                && Double.isFinite(lat) && Double.isFinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    public record EtaResult(Long etaSeconds, Instant estimatedDeliveryAt) {
        public static EtaResult unavailable() {
            return new EtaResult(null, null);
        }
    }
}
