package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.NearbyRiderResponse;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.repositories.DispatchOfferRepository;
import com.tomato_live.backend.repositories.DispatchOfferRepository.RiderPendingOfferCount;
import com.tomato_live.backend.repositories.RiderRepository;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RiderSearchService {

    private static final int INITIAL_SCAN_MULTIPLIER = 4;
    private static final int MIN_SCAN_LIMIT = 50;

    /**
     * Atomically removes a stale GEO member ONLY if its presence key is still absent.
     * Prevents racing with a rider who refreshes their location concurrently.
     *
     * KEYS[1] = tomato:riders:geo
     * KEYS[2] = tomato:rider:{riderId}:presence
     * ARGV[1] = riderId (UUID string)
     */
    private static final DefaultRedisScript<Long> REMOVE_IF_STALE_SCRIPT = new DefaultRedisScript<>(
            """
            if redis.call('EXISTS', KEYS[2]) == 0 then
                return redis.call('ZREM', KEYS[1], ARGV[1])
            end
            return 0
            """,
            Long.class
    );

    private final StringRedisTemplate stringRedisTemplate;
    private final RiderRepository riderRepository;
    private final DispatchOfferRepository dispatchOfferRepository;

    public RiderSearchService(
            StringRedisTemplate stringRedisTemplate,
            RiderRepository riderRepository,
            DispatchOfferRepository dispatchOfferRepository
    ) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.riderRepository = riderRepository;
        this.dispatchOfferRepository = dispatchOfferRepository;
    }

    /**
     * Finds nearby eligible riders ordered by ascending distance (meters).
     *
     * Has NO fixed candidate exhaustion cap: keeps expanding the GEOSEARCH window
     * until `limit` eligible riders are found or the entire search radius is exhausted.
     * Atomically removes stale GEO members whose presence key is confirmed missing.
     * PostgreSQL remains authoritative for rider eligibility and capacity (capacity - activeOrders).
     */
    @Transactional(readOnly = true)
    public List<NearbyRiderResponse> findNearbyEligibleRiders(
            double latitude,
            double longitude,
            double radiusKilometers,
            int limit
    ) {
        if (!Double.isFinite(latitude) || latitude < RiderLocationService.MIN_LATITUDE || latitude > RiderLocationService.MAX_LATITUDE) {
            throw new IllegalArgumentException("latitude must be between " + RiderLocationService.MIN_LATITUDE + " and " + RiderLocationService.MAX_LATITUDE);
        }
        if (!Double.isFinite(longitude) || longitude < RiderLocationService.MIN_LONGITUDE || longitude > RiderLocationService.MAX_LONGITUDE) {
            throw new IllegalArgumentException("longitude must be between " + RiderLocationService.MIN_LONGITUDE + " and " + RiderLocationService.MAX_LONGITUDE);
        }
        if (!Double.isFinite(radiusKilometers) || radiusKilometers <= 0) {
            throw new IllegalArgumentException("radiusKilometers must be greater than 0");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be greater than 0");
        }

        int scanLimit = Math.max(limit * INITIAL_SCAN_MULTIPLIER, MIN_SCAN_LIMIT);
        List<NearbyRiderResponse> eligible = new ArrayList<>(limit);
        int alreadyEvaluated = 0;

        while (true) {
            GeoResults<GeoLocation<String>> results = stringRedisTemplate.opsForGeo().search(
                    RiderLocationService.RIDERS_GEO_KEY,
                    GeoReference.fromCoordinate(longitude, latitude),
                    new Distance(radiusKilometers, Metrics.KILOMETERS),
                    GeoSearchCommandArgs.newGeoSearchArgs()
                            .includeDistance()
                            .sortAscending()
                            .limit(scanLimit)
            );

            List<GeoResult<GeoLocation<String>>> allResults = results != null ? results.getContent() : List.of();
            if (allResults.isEmpty() || alreadyEvaluated >= allResults.size()) {
                break;
            }

            List<GeoResult<GeoLocation<String>>> batch = allResults.subList(alreadyEvaluated, allResults.size());
            alreadyEvaluated = allResults.size();

            int removedStaleCount = filterAndCollectEligible(batch, eligible, limit);
            // Because stale entries were removed from the GEO sorted set, rewind offset accordingly
            alreadyEvaluated = Math.max(0, alreadyEvaluated - removedStaleCount);

            if (eligible.size() >= limit) {
                break;
            }
            // Stop ONLY when the entire radius has been exhausted (no fixed 1,000 cap)
            if (allResults.size() < scanLimit) {
                break;
            }
            // Grow scan window safely without overflowing int
            scanLimit = scanLimit > Integer.MAX_VALUE / 2 ? Integer.MAX_VALUE : scanLimit * 2;
        }

        return eligible;
    }

    private int filterAndCollectEligible(
            List<GeoResult<GeoLocation<String>>> batch,
            List<NearbyRiderResponse> eligible,
            int limit
    ) {
        List<Candidate> parsedCandidates = new ArrayList<>(batch.size());
        for (GeoResult<GeoLocation<String>> geoResult : batch) {
            String member = geoResult.getContent().getName();
            if (member == null || member.isBlank()) {
                continue;
            }
            UUID riderId;
            try {
                riderId = UUID.fromString(member);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            double distanceMeters = geoResult.getDistance() != null
                    ? geoResult.getDistance().in(Metrics.KILOMETERS).getValue() * 1000.0
                    : 0.0;
            parsedCandidates.add(new Candidate(riderId, member, distanceMeters));
        }

        if (parsedCandidates.isEmpty()) {
            return 0;
        }

        // Batch-check presence keys (authoritative online status) via single MGET
        List<String> presenceKeys = parsedCandidates.stream()
                .map(c -> RiderLocationService.presenceKey(c.rawId()))
                .toList();
        List<String> presenceValues = stringRedisTemplate.opsForValue().multiGet(presenceKeys);

        List<Candidate> onlineCandidates = new ArrayList<>(parsedCandidates.size());
        int removedStale = 0;

        for (int i = 0; i < parsedCandidates.size(); i++) {
            Candidate candidate = parsedCandidates.get(i);
            String presence = (presenceValues != null && i < presenceValues.size()) ? presenceValues.get(i) : null;
            if (presence != null && !presence.isBlank()) {
                onlineCandidates.add(candidate);
            } else {
                // Atomically recheck presence inside Lua before removing stale GEO member
                Long removed = stringRedisTemplate.execute(
                        REMOVE_IF_STALE_SCRIPT,
                        List.of(RiderLocationService.RIDERS_GEO_KEY, RiderLocationService.presenceKey(candidate.rawId())),
                        candidate.rawId()
                );
                if (removed != null && removed > 0) {
                    removedStale++;
                }
            }
        }

        if (onlineCandidates.isEmpty()) {
            return removedStale;
        }

        // Batch-check latest location hash existence via a single Redis pipeline
        List<Object> locationExistsResults = stringRedisTemplate.executePipelined(
                (RedisCallback<Object>) connection -> {
                    for (Candidate candidate : onlineCandidates) {
                        byte[] keyBytes = RiderLocationService.locationKey(candidate.rawId())
                                .getBytes(StandardCharsets.UTF_8);
                        connection.keyCommands().exists(keyBytes);
                    }
                    return null;
                }
        );

        List<Candidate> activeLocationCandidates = new ArrayList<>(onlineCandidates.size());
        List<UUID> candidateIds = new ArrayList<>(onlineCandidates.size());
        for (int i = 0; i < onlineCandidates.size(); i++) {
            Object existsObj = (locationExistsResults != null && i < locationExistsResults.size())
                    ? locationExistsResults.get(i)
                    : null;
            if (Boolean.TRUE.equals(existsObj)) {
                Candidate c = onlineCandidates.get(i);
                activeLocationCandidates.add(c);
                candidateIds.add(c.riderId());
            }
        }

        if (candidateIds.isEmpty()) {
            return removedStale;
        }

        // Fetch authoritative rider + user eligibility from PostgreSQL in ONE batched query (no N+1)
        List<Rider> riders = riderRepository.findAllByIdInWithUser(candidateIds);
        Map<UUID, Rider> ridersById = new HashMap<>(riders.size());
        for (Rider rider : riders) {
            ridersById.put(rider.getId(), rider);
        }

        // Batch-fetch unexpired pending offer counts in ONE query (zero N+1) so effective capacity is:
        // capacity - activeOrders - unexpiredPendingOffers
        List<RiderPendingOfferCount> pendingCounts =
                dispatchOfferRepository.countUnexpiredPendingOffersByRiderIds(candidateIds, java.time.Instant.now());
        Map<UUID, Long> pendingByRiderId = new HashMap<>();
        if (pendingCounts != null) {
            for (RiderPendingOfferCount row : pendingCounts) {
                pendingByRiderId.put(row.getRiderId(), row.getPendingCount());
            }
        }

        // Preserve Redis ascending distance ordering while filtering by DB eligibility and effective capacity
        for (Candidate candidate : activeLocationCandidates) {
            Rider rider = ridersById.get(candidate.riderId());
            if (rider == null) {
                continue;
            }
            if (!rider.getUser().isEnabled() || !rider.isActive()) {
                continue;
            }
            long pendingOffers = pendingByRiderId.getOrDefault(rider.getId(), 0L);
            long effectiveCapacity = rider.getAvailableCapacity() - pendingOffers;
            if (effectiveCapacity <= 0) {
                continue;
            }

            eligible.add(new NearbyRiderResponse(
                    rider.getId(),
                    candidate.distanceMeters(),
                    (int) effectiveCapacity
            ));
            if (eligible.size() >= limit) {
                break;
            }
        }

        return removedStale;
    }

    private record Candidate(UUID riderId, String rawId, double distanceMeters) {
    }
}
