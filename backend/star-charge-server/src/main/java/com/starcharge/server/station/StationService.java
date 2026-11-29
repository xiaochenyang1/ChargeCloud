package com.starcharge.server.station;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class StationService {
    private final StationMapper mapper;

    public StationService(StationMapper mapper) {
        this.mapper = mapper;
    }

    public StationPage<PublicStation> list(long afterId, int size) {
        List<PublicStation> stations = mapper.findPublicStations(afterId, size + 1);
        return StationPage.from(stations, size);
    }
}
