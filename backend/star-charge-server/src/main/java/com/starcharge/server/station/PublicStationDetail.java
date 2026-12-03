package com.starcharge.server.station;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.starcharge.server.admin.StationPricing;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

@JsonIgnoreProperties("currentUnitRate")
public class PublicStationDetail extends ListedStation {
    public final ConnectorAvailability ac;
    public final ConnectorAvailability dc;
    public StationPricing.CurrentPrice currentPrice;

    public PublicStationDetail(long id, String name, String city, String address, BigDecimal longitude, BigDecimal latitude,
                               String openingHours, String contactPhone, String operatingStatus, long deviceCount,
                               long gunCount, long availableGunCount, BigDecimal maxAvailablePowerKw,
                               long acCount, long acAvailable, long dcCount, long dcAvailable) {
        super(id, name, city, address, longitude, latitude, openingHours, contactPhone, operatingStatus,
                deviceCount, gunCount, availableGunCount, maxAvailablePowerKw, null);
        ac = new ConnectorAvailability(acCount, acAvailable);
        dc = new ConnectorAvailability(dcCount, dcAvailable);
    }

    @Schema(description = "单一枪位类型的登记与空闲数量")
    public static class ConnectorAvailability {
        @Schema(description = "该类型的已登记枪位数量")
        public final long gunCount;
        @Schema(description = "该类型在查询时符合空闲条件的枪位数量")
        public final long availableGunCount;

        ConnectorAvailability(long gunCount, long availableGunCount) {
            this.gunCount = gunCount;
            this.availableGunCount = availableGunCount;
        }
    }
}
