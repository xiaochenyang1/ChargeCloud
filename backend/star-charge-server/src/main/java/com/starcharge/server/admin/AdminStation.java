package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.starcharge.server.station.PublicStation;
import io.swagger.v3.oas.annotations.media.Schema;

public class AdminStation extends PublicStation {
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    @Schema(type = "string", example = "1")
    public final long tenantId;
    public final String stationCode;
    public final boolean published;

    AdminStation(long id, String name, String city, String address, long tenantId, String stationCode,
                 boolean published, java.math.BigDecimal longitude, java.math.BigDecimal latitude,
                 String openingHours, String contactPhone, String operatingStatus) {
        super(id, name, city, address, longitude, latitude, openingHours, contactPhone, operatingStatus);
        this.tenantId = tenantId;
        this.stationCode = stationCode;
        this.published = published;
    }
}
