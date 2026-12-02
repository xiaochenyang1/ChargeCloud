package com.starcharge.server.station;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class StationService {
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    private static final int NEARBY_RADIUS_METERS = 20000;
    private static final int NEARBY_LIMIT = 20;
    private final StationMapper mapper;

    public StationService(StationMapper mapper) {
        this.mapper = mapper;
    }

    public StationPage<PublicStation> list(long afterId, int size) {
        List<PublicStation> stations = mapper.findPublicStations(afterId, size + 1);
        return StationPage.from(stations, size);
    }

    public List<NearbyStation> nearby(BigDecimal longitude, BigDecimal latitude) {
        double latitudeSpan = Math.toDegrees(NEARBY_RADIUS_METERS / EARTH_RADIUS_METERS);
        return mapper.findNearbyStations(longitude, latitude, latitude.doubleValue() - latitudeSpan,
                latitude.doubleValue() + latitudeSpan, EARTH_RADIUS_METERS, NEARBY_RADIUS_METERS, NEARBY_LIMIT);
    }
}
