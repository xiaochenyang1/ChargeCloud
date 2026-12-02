package com.starcharge.server.station;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;

public class ListedStation extends PublicStation {
    public final Availability availability;

    public ListedStation(long id, String name, String city, String address, BigDecimal longitude, BigDecimal latitude,
                         String openingHours, String contactPhone, String operatingStatus, long deviceCount, long gunCount,
                         long availableGunCount, BigDecimal maxAvailablePowerKw) {
        super(id, name, city, address, longitude, latitude, openingHours, contactPhone, operatingStatus);
        availability = new Availability(deviceCount, gunCount, availableGunCount, maxAvailablePowerKw);
    }

    public static class Availability {
        @Schema(description = "已登记的充电设备数量")
        public final long deviceCount;
        @Schema(description = "已登记的枪位总数")
        public final long gunCount;
        @Schema(description = "设备在线且未维护、上报空闲且未被订单占用的枪位数")
        public final long availableGunCount;
        @Schema(description = "空闲枪中的最高额定功率（kW），无空闲枪时为 null", nullable = true)
        public final BigDecimal maxAvailablePowerKw;

        Availability(long deviceCount, long gunCount, long availableGunCount, BigDecimal maxAvailablePowerKw) {
            this.deviceCount = deviceCount;
            this.gunCount = gunCount;
            this.availableGunCount = availableGunCount;
            this.maxAvailablePowerKw = maxAvailablePowerKw;
        }
    }
}
