package com.starcharge.server.station;

import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class StationService {
    private final StationMapper mapper;

    public StationService(StationMapper mapper) {
        this.mapper = mapper;
    }

    public StationPage list(long afterId, int size) {
        List<PublicStation> stations = mapper.findPublicStations(afterId, size + 1);
        if (stations.size() <= size) {
            return new StationPage(stations, null);
        }
        return new StationPage(stations.subList(0, size), stations.get(size - 1).getId());
    }
}
