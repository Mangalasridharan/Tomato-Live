package com.tomato_live.backend.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record RiderLocationRequest(
        @JsonAlias("latitude")
        Double lat,
        @JsonAlias("longitude")
        Double lng
) {
}
