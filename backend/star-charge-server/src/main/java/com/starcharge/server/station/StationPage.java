package com.starcharge.server.station;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.List;

public class StationPage {
    private final List<PublicStation> items;
    private final Long nextAfterId;

    public StationPage(List<PublicStation> items, Long nextAfterId) {
        this.items = items;
        this.nextAfterId = nextAfterId;
    }

    public List<PublicStation> getItems() {
        return items;
    }

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    public Long getNextAfterId() {
        return nextAfterId;
    }
}
