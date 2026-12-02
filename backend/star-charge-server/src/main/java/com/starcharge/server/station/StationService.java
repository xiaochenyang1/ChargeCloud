package com.starcharge.server.station;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.StationPricing;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationService {
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    private static final int NEARBY_RADIUS_METERS = 20000;
    private static final int NEARBY_LIMIT = 20;
    private final StationMapper mapper;
    private final StationPricing pricing;
    private final StationRegions regions;

    public StationService(StationMapper mapper, StationPricing pricing, StationRegions regions) {
        this.mapper = mapper;
        this.pricing = pricing;
        this.regions = regions;
    }

    public StationPage<ListedStation> list(long afterId, int size, int minAvailableGuns, BigDecimal minPowerKw, String regionCode) {
        List<ListedStation> stations = mapper.findPublicStations(afterId, size + 1, new Filter(minAvailableGuns, minPowerKw, regions.find(regionCode)));
        return StationPage.from(stations, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicStationDetail detail(long stationId) {
        PublicStationDetail detail = mapper.findPublicDetail(stationId);
        if (detail == null) {
            throw new AdminProblem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "站点不存在或未公开");
        }
        detail.currentPrice = pricing.currentPrice(stationId);
        return detail;
    }

    public List<NearbyStation> nearby(BigDecimal longitude, BigDecimal latitude, Integer minAvailableGuns, BigDecimal minPowerKw, String regionCode) {
        double latitudeSpan = Math.toDegrees(NEARBY_RADIUS_METERS / EARTH_RADIUS_METERS);
        return mapper.findNearbyStations(longitude, latitude, latitude.doubleValue() - latitudeSpan,
                latitude.doubleValue() + latitudeSpan, EARTH_RADIUS_METERS, NEARBY_RADIUS_METERS, NEARBY_LIMIT,
                new Filter(minAvailableGuns, minPowerKw, regions.find(regionCode)));
    }

    static class Filter {
        final int minimum;
        final BigDecimal power;
        final StationRegions.Region region;

        Filter(Integer minAvailableGuns, BigDecimal minPowerKw, StationRegions.Region region) {
            power = minPowerKw == null ? BigDecimal.ZERO : minPowerKw;
            minimum = Math.max(minAvailableGuns == null ? 0 : minAvailableGuns, power.signum());
            this.region = region;
        }
    }
}
