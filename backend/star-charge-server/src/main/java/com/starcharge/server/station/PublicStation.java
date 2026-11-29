package com.starcharge.server.station;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

public class PublicStation {
    private final long id;
    private final String name;
    private final String city;
    private final String address;

    public PublicStation(long id, String name, String city, String address) {
        this.id = id;
        this.name = name;
        this.city = city;
        this.address = address;
    }

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    @Schema(type = "string", example = "1")
    public long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getCity() {
        return city;
    }

    public String getAddress() {
        return address;
    }
}
