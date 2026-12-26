package com.tomato_live.backend.services;

import com.tomato_live.backend.dto.RiderLocationRequest;
import com.tomato_live.backend.dto.RiderLocationResponse;
import com.tomato_live.backend.models.Rider;
import com.tomato_live.backend.models.User;
import com.tomato_live.backend.models.UserRole;
import com.tomato_live.backend.repositories.RiderRepository;
import com.tomato_live.backend.services.RiderLocationService.ForbiddenException;
import com.tomato_live.backend.services.RiderLocationService.RedisUnavailableException;
import com.tomato_live.backend.services.RiderLocationService.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RiderLocationServiceTest {

    @Mock
    private RiderRepository riderRepository;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    private RiderLocationService service;
    private User riderUser;
    private Rider rider;

    @BeforeEach
    void setUp() {
        service = new RiderLocationService(riderRepository, stringRedisTemplate, eventPublisher, 60L);
        riderUser = User.builder()
                .id(UUID.randomUUID())
                .role(UserRole.RIDER)
                .enabled(true)
                .build();
        rider = Rider.builder()
                .id(UUID.randomUUID())
                .user(riderUser)
                .capacity(2)
                .activeOrders(0)
                .active(true)
                .build();
    }

    @Test
    @SuppressWarnings("unchecked")
    void validLocationUpdateExecutesAtomicScriptWithLngBeforeLatAndTtl() {
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.of(rider));
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(1L);

        RiderLocationResponse response = service.updateLocation(
                rider.getId(),
                new RiderLocationRequest(12.9716, 77.5946),
                riderUser
        );

        assertEquals(rider.getId(), response.riderId());
        assertEquals(12.9716, response.lat());
        assertEquals(77.5946, response.lng());
        assertNotNull(response.updatedAt());

        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object> arg1 = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> arg2 = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> arg3 = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> arg4 = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> arg5 = ArgumentCaptor.forClass(Object.class);

        verify(stringRedisTemplate).execute(
                any(RedisScript.class),
                keysCaptor.capture(),
                arg1.capture(),
                arg2.capture(),
                arg3.capture(),
                arg4.capture(),
                arg5.capture()
        );

        assertEquals(List.of(
                "tomato:riders:geo",
                "tomato:rider:" + rider.getId() + ":presence",
                "tomato:rider:" + rider.getId() + ":location"
        ), keysCaptor.getValue());
        assertEquals(rider.getId().toString(), arg1.getValue());
        assertEquals("77.5946", arg2.getValue()); // longitude first
        assertEquals("12.9716", arg3.getValue()); // latitude second
        assertEquals("60", arg5.getValue());      // TTL seconds
        verify(eventPublisher).publishEvent(any(com.tomato_live.backend.events.RiderLocationUpdatedEvent.class));
    }

    @Test
    void missingOrInvalidCoordinatesAreRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(null, 77.5), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, null), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(86.0, 77.5), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(-86.0, 77.5), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 181.0), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(Double.NaN, 77.5), riderUser));
        assertThrows(IllegalArgumentException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, Double.POSITIVE_INFINITY), riderUser));
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void customerAndRestaurantRolesAreRejected() {
        User customer = User.builder().id(UUID.randomUUID()).role(UserRole.CUSTOMER).enabled(true).build();
        User restaurant = User.builder().id(UUID.randomUUID()).role(UserRole.RESTAURANT).enabled(true).build();

        assertThrows(ForbiddenException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), customer));
        assertThrows(ForbiddenException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), restaurant));
        verifyNoInteractions(riderRepository, stringRedisTemplate);
    }

    @Test
    void riderCannotUpdateAnotherRidersLocation() {
        User otherRiderUser = User.builder().id(UUID.randomUUID()).role(UserRole.RIDER).enabled(true).build();
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.of(rider));

        assertThrows(ForbiddenException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), otherRiderUser));
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void disabledOrInactiveRiderIsRejected() {
        riderUser.setEnabled(false);
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.of(rider));
        assertThrows(ForbiddenException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), riderUser));

        riderUser.setEnabled(true);
        rider.setActive(false);
        assertThrows(ForbiddenException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), riderUser));
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void missingRiderProfileReturnsNotFound() {
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9, 77.5), riderUser));
    }

    @Test
    @SuppressWarnings("unchecked")
    void riderAtFullCapacityCanStillUpdateLocation() {
        rider.setActiveOrders(rider.getCapacity());
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.of(rider));
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(1L);

        RiderLocationResponse response = service.updateLocation(
                rider.getId(),
                new RiderLocationRequest(12.9716, 77.5946),
                riderUser
        );
        assertEquals(rider.getId(), response.riderId());
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureThrowsControlledUnavailableException() {
        when(riderRepository.findByIdWithUser(rider.getId())).thenReturn(Optional.of(rider));
        when(stringRedisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("connection refused to secret-host:6379"));

        RedisUnavailableException ex = assertThrows(RedisUnavailableException.class, () ->
                service.updateLocation(rider.getId(), new RiderLocationRequest(12.9716, 77.5946), riderUser));
        assertFalse(ex.getMessage().contains("secret-host"));
    }
}
