package com.starcharge.server.station;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.StationPricing;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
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
    private final Clock clock;

    public StationService(StationMapper mapper, StationPricing pricing, StationRegions regions, Clock clock) {
        this.mapper = mapper;
        this.pricing = pricing;
        this.regions = regions;
        this.clock = clock;
    }

    public StationDirectoryPage list(long afterId, int size, int minAvailableGuns, BigDecimal minPowerKw,
                                           String regionCode, boolean byPrice, String priceCursor) {
        if ((byPrice && afterId != 0) || (!byPrice && priceCursor != null)) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "分页参数与排序方式不匹配");
        }
        StationPriceOrder priceOrder = byPrice ? priceOrder(priceCursor) : null;
        List<ListedStation> stations = mapper.findPublicStations(afterId, size + 1,
                new Filter(minAvailableGuns, minPowerKw, regions.find(regionCode)), priceOrder);
        return StationDirectoryPage.from(stations, size, priceOrder);
    }

    private StationPriceOrder priceOrder(String cursor) {
        return StationPriceOrder.at(LocalDateTime.now(clock).withNano(0), cursor);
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

    public List<NearbyStation> nearby(BigDecimal longitude, BigDecimal latitude, Integer minAvailableGuns, BigDecimal minPowerKw,
                                      String regionCode, boolean byPrice) {
        double latitudeSpan = Math.toDegrees(NEARBY_RADIUS_METERS / EARTH_RADIUS_METERS);
        return mapper.findNearbyStations(longitude, latitude, latitude.doubleValue() - latitudeSpan,
                latitude.doubleValue() + latitudeSpan, EARTH_RADIUS_METERS, NEARBY_RADIUS_METERS, NEARBY_LIMIT,
                new Filter(minAvailableGuns, minPowerKw, regions.find(regionCode)), byPrice ? priceOrder(null) : null);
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
