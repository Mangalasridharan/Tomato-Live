package com.tomato_live.backend.services;

import com.tomato_live.backend.models.OrderStatus;
import com.tomato_live.backend.services.EtaService.EtaResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EtaServiceTest {

    private EtaService etaService;

    @BeforeEach
    void setUp() {
        etaService = new EtaService(20.0, 1.3, 900L, 120L);
    }

    @Test
    void identicalCoordinatesProduceZeroDistance() {
        assertEquals(0.0, etaService.haversineDistanceKm(12.9716, 77.5946, 12.9716, 77.5946));
    }

    @Test
    void haversineMatchesKnownBengaluruDistance() {
        // Indiranagar (12.9719, 77.6412) to Koramangala (12.9352, 77.6245) ≈ 4.46 km
        double km = etaService.haversineDistanceKm(12.9719, 77.6412, 12.9352, 77.6245);
        assertTrue(km > 4.2 && km < 4.7, "Expected ~4.46 km, got " + km);
    }

    @Test
    void riderApproachingCustomerReducesPickedUpEta() {
        Instant now = Instant.now();
        EtaResult far = etaService.calculateEta(
                OrderStatus.PICKED_UP, now, 12.9719, 77.6412, 12.9352, 77.6245,
                12.9719, 77.6412, true, now
        );
        EtaResult near = etaService.calculateEta(
                OrderStatus.PICKED_UP, now, 12.9719, 77.6412, 12.9352, 77.6245,
                12.9450, 77.6290, true, now
        );
        assertNotNull(far.etaSeconds());
        assertNotNull(near.etaSeconds());
        assertTrue(near.etaSeconds() < far.etaSeconds());
    }

    @Test
    void deliveredProducesZeroAndCancelledProducesNullEta() {
        Instant now = Instant.now();
        EtaResult delivered = etaService.calculateEta(
                OrderStatus.DELIVERED, now, 12.97, 77.64, 12.93, 77.62, null, null, false, now
        );
        assertEquals(0L, delivered.etaSeconds());
        assertEquals(now, delivered.estimatedDeliveryAt());

        EtaResult cancelled = etaService.calculateEta(
                OrderStatus.CANCELLED, now, 12.97, 77.64, 12.93, 77.62, null, null, false, now
        );
        assertNull(cancelled.etaSeconds());
        assertNull(cancelled.estimatedDeliveryAt());
    }

    @Test
    void missingRiderCoordinatesReturnUnavailableEtaForReadyAndPickedUp() {
        Instant now = Instant.now();
        EtaResult ready = etaService.calculateEta(
                OrderStatus.READY, now, 12.97, 77.64, 12.93, 77.62, null, null, false, now
        );
        assertNull(ready.etaSeconds());

        EtaResult pickedUp = etaService.calculateEta(
                OrderStatus.PICKED_UP, now, 12.97, 77.64, 12.93, 77.62, null, null, true, now
        );
        assertNull(pickedUp.etaSeconds());
    }

    @Test
    void invalidSpeedConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new EtaService(0.0, 1.3, 900, 120));
        assertThrows(IllegalArgumentException.class, () -> new EtaService(-10.0, 1.3, 900, 120));
        assertThrows(IllegalArgumentException.class, () -> new EtaService(Double.NaN, 1.3, 900, 120));
    }
}
