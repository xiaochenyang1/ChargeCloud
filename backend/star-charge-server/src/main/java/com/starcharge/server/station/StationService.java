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

    public StationPage<ListedStation> list(long afterId, int size, int minAvailableGuns, BigDecimal minPowerKw) {
        List<ListedStation> stations = mapper.findPublicStations(afterId, size + 1, new Filter(minAvailableGuns, minPowerKw));
        return StationPage.from(stations, size);
    }

    public List<NearbyStation> nearby(BigDecimal longitude, BigDecimal latitude, Integer minAvailableGuns, BigDecimal minPowerKw) {
        double latitudeSpan = Math.toDegrees(NEARBY_RADIUS_METERS / EARTH_RADIUS_METERS);
        return mapper.findNearbyStations(longitude, latitude, latitude.doubleValue() - latitudeSpan,
                latitude.doubleValue() + latitudeSpan, EARTH_RADIUS_METERS, NEARBY_RADIUS_METERS, NEARBY_LIMIT,
                new Filter(minAvailableGuns, minPowerKw));
    }

    static class Filter {
        final int minimum;
        final BigDecimal power;

        Filter(Integer minAvailableGuns, BigDecimal minPowerKw) {
            power = minPowerKw == null ? BigDecimal.ZERO : minPowerKw;
            minimum = Math.max(minAvailableGuns == null ? 0 : minAvailableGuns, power.signum());
        }
    }
}
