package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.NearbyRiderResponse;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.RiderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.domain.geo.GeoReference;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RiderSearchServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private GeoOperations<String, String> geoOperations;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private RiderRepository riderRepository;

    @Mock
    private DispatchOfferRepository dispatchOfferRepository;

    private RiderSearchService searchService;

    @BeforeEach
    void setUp() {
        searchService = new RiderSearchService(stringRedisTemplate, riderRepository, dispatchOfferRepository);
        lenient().when(stringRedisTemplate.opsForGeo()).thenReturn(geoOperations);
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(dispatchOfferRepository.countUnexpiredPendingOffersByRiderIds(any(), any())).thenReturn(List.of());
    }

    private GeoResult<GeoLocation<String>> geoResult(UUID riderId, double meters) {
        return new GeoResult<>(
                new GeoLocation<>(riderId.toString(), null),
                new Distance(meters / 1000.0, Metrics.KILOMETERS)
        );
    }

    private Rider rider(UUID id, boolean enabled, boolean active, int capacity, int activeOrders) {
        User user = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(enabled).build();
        return Rider.builder()
                .id(id)
                .user(user)
                .capacity(capacity)
                .activeOrders(activeOrders)
                .active(active)
                .build();
    }

    @Test
    void filtersOfflineFullDisabledInactiveAndPreservesDistanceOrder() {
        UUID offlineId = UUID.randomUUID();
        UUID fullId = UUID.randomUUID();
        UUID disabledId = UUID.randomUUID();
        UUID inactiveId = UUID.randomUUID();
        UUID eligibleNearId = UUID.randomUUID();
        UUID eligibleFarId = UUID.randomUUID();

        when(geoOperations.search(
                eq(RiderLocationService.RIDERS_GEO_KEY),
                any(GeoReference.class),
                any(Distance.class),
                any(GeoSearchCommandArgs.class)
        )).thenReturn(new GeoResults<>(List.of(
                geoResult(offlineId, 100),
                geoResult(fullId, 200),
                geoResult(disabledId, 300),
                geoResult(inactiveId, 400),
                geoResult(eligibleNearId, 500),
                geoResult(eligibleFarId, 800)
        )));

        // offlineId has null presence; others are online
        when(valueOperations.multiGet(anyList())).thenReturn(Arrays.asList(
                null, "ts", "ts", "ts", "ts", "ts"
        ));
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class))).thenReturn(List.of(
                Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, Boolean.TRUE, Boolean.TRUE
        ));
        when(riderRepository.findAllByIdInWithUser(anyList())).thenReturn(List.of(
                rider(eligibleFarId, true, true, 3, 1),
                rider(fullId, true, true, 2, 2),
                rider(disabledId, false, true, 2, 0),
                rider(inactiveId, true, false, 2, 0),
                rider(eligibleNearId, true, true, 2, 0)
        ));

        List<NearbyRiderResponse> results = searchService.findNearbyEligibleRiders(12.9716, 77.5946, 5.0, 2);

        assertEquals(2, results.size());
        assertEquals(eligibleNearId, results.get(0).riderId());
        assertEquals(500.0, results.get(0).distanceMeters(), 0.01);
        assertEquals(2, results.get(0).availableCapacity());

        assertEquals(eligibleFarId, results.get(1).riderId());
        assertEquals(800.0, results.get(1).distanceMeters(), 0.01);
        assertEquals(2, results.get(1).availableCapacity());
    }

    @Test
    void returnsEmptyListWhenNoGeoCandidatesExist() {
        when(geoOperations.search(
                eq(RiderLocationService.RIDERS_GEO_KEY),
                any(GeoReference.class),
                any(Distance.class),
                any(GeoSearchCommandArgs.class)
        )).thenReturn(new GeoResults<>(List.of()));

        List<NearbyRiderResponse> results = searchService.findNearbyEligibleRiders(12.9716, 77.5946, 5.0, 5);
        assertTrue(results.isEmpty());
        verifyNoInteractions(riderRepository);
    }

    @Test
    void validatesSearchParameters() {
        assertThrows(IllegalArgumentException.class, () -> searchService.findNearbyEligibleRiders(90, 77, 5, 1));
        assertThrows(IllegalArgumentException.class, () -> searchService.findNearbyEligibleRiders(12, 181, 5, 1));
        assertThrows(IllegalArgumentException.class, () -> searchService.findNearbyEligibleRiders(12, 77, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> searchService.findNearbyEligibleRiders(12, 77, 5, 0));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findsEligibleRidersBeyond1000StaleEntries() {
        int staleCount = 1005;
        List<GeoResult<GeoLocation<String>>> all = new java.util.ArrayList<>(staleCount + 2);
        List<String> presence = new java.util.ArrayList<>(staleCount + 2);

        for (int i = 0; i < staleCount; i++) {
            all.add(geoResult(UUID.randomUUID(), 10 + i));
            presence.add(null);
        }
        UUID eligible1 = UUID.randomUUID();
        UUID eligible2 = UUID.randomUUID();
        all.add(geoResult(eligible1, 1500));
        presence.add("ts");
        all.add(geoResult(eligible2, 1600));
        presence.add("ts");

        when(geoOperations.search(
                eq(RiderLocationService.RIDERS_GEO_KEY),
                any(GeoReference.class),
                any(Distance.class),
                any(GeoSearchCommandArgs.class)
        )).thenAnswer(inv -> {
            return new GeoResults<>(all);
        });
        when(valueOperations.multiGet(anyList())).thenReturn(presence);
        when(stringRedisTemplate.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any()))
                .thenReturn(1L);
        when(stringRedisTemplate.executePipelined(any(RedisCallback.class)))
                .thenReturn(List.of(Boolean.TRUE, Boolean.TRUE));
        when(riderRepository.findAllByIdInWithUser(anyList()))
                .thenReturn(List.of(
                        rider(eligible1, true, true, 2, 0),
                        rider(eligible2, true, true, 2, 0)
                ));

        List<NearbyRiderResponse> found = searchService.findNearbyEligibleRiders(12.9716, 77.5946, 5.0, 2);

        assertEquals(2, found.size());
        assertEquals(eligible1, found.get(0).riderId());
        assertEquals(eligible2, found.get(1).riderId());
    }
}
