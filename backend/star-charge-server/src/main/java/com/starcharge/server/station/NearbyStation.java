package com.starcharge.server.station;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

public class NearbyStation extends PublicStation {
    @Schema(description = "球面直线距离，四舍五入到米", example = "560")
    public final long distanceMeters;

    public NearbyStation(long id, String name, String city, String address, BigDecimal longitude, BigDecimal latitude,
                         String openingHours, String contactPhone, String operatingStatus, double distanceMeters) {
        super(id, name, city, address, longitude, latitude, openingHours, contactPhone, operatingStatus);
        this.distanceMeters = Math.round(distanceMeters);
    }
}
