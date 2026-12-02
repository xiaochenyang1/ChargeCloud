package com.starcharge.server.station;

import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface StationMapper {
    String STATION_COLUMNS = "s.id, s.name, s.city, s.address, s.longitude, s.latitude, s.opening_hours, s.contact_phone, s.operating_status";
    String PUBLIC_STATIONS = " FROM charge_station s JOIN operator_tenant t ON t.id=s.tenant_id " +
            "WHERE s.published=TRUE AND s.operating_status='OPEN' AND t.enabled=TRUE ";

    @Select("SELECT " + STATION_COLUMNS + PUBLIC_STATIONS + "AND s.id > #{afterId} " +
            "ORDER BY s.id LIMIT #{limit}")
    @ConstructorArgs({
        @Arg(column = "id", javaType = long.class, id = true),
        @Arg(column = "name", javaType = String.class),
        @Arg(column = "city", javaType = String.class),
        @Arg(column = "address", javaType = String.class),
        @Arg(column = "longitude", javaType = java.math.BigDecimal.class),
        @Arg(column = "latitude", javaType = java.math.BigDecimal.class),
        @Arg(column = "opening_hours", javaType = String.class),
        @Arg(column = "contact_phone", javaType = String.class),
        @Arg(column = "operating_status", javaType = String.class)
    })
    List<PublicStation> findPublicStations(@Param("afterId") long afterId, @Param("limit") int limit);

    // 先按纬度缩小候选范围，再用球面距离筛选；经度跨日界线也能正确计算。
    @Select("SELECT * FROM (SELECT " + STATION_COLUMNS + ", 2 * #{earthRadius} * ASIN(SQRT(LEAST(1, " +
            "POWER(SIN(RADIANS(s.latitude - #{latitude}) / 2), 2) + " +
            "COS(RADIANS(#{latitude})) * COS(RADIANS(s.latitude)) * " +
            "POWER(SIN(RADIANS(s.longitude - #{longitude}) / 2), 2)))) AS distance_meters" + PUBLIC_STATIONS +
            "AND s.latitude BETWEEN -90 AND 90 AND s.latitude BETWEEN #{minLatitude} AND #{maxLatitude} " +
            "AND s.longitude BETWEEN -180 AND 180) nearby WHERE distance_meters <= #{radius} " +
            "ORDER BY distance_meters, id LIMIT #{limit}")
    @ConstructorArgs({
        @Arg(column = "id", javaType = long.class, id = true),
        @Arg(column = "name", javaType = String.class),
        @Arg(column = "city", javaType = String.class),
        @Arg(column = "address", javaType = String.class),
        @Arg(column = "longitude", javaType = BigDecimal.class),
        @Arg(column = "latitude", javaType = BigDecimal.class),
        @Arg(column = "opening_hours", javaType = String.class),
        @Arg(column = "contact_phone", javaType = String.class),
        @Arg(column = "operating_status", javaType = String.class),
        @Arg(column = "distance_meters", javaType = double.class)
    })
    List<NearbyStation> findNearbyStations(@Param("longitude") BigDecimal longitude, @Param("latitude") BigDecimal latitude,
                                           @Param("minLatitude") double minLatitude, @Param("maxLatitude") double maxLatitude,
                                           @Param("earthRadius") double earthRadius, @Param("radius") int radius,
                                           @Param("limit") int limit);
}
