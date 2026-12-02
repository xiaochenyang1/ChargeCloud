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
    String AVAILABLE = "d.connection_status='ONLINE' AND d.heartbeat_until>CURRENT_TIMESTAMP(3) " +
            "AND d.maintenance_enabled=FALSE AND g.gun_status='IDLE' AND o.active_gun_id IS NULL";
    String ORDER_OCCUPANCY = " LEFT JOIN charge_order o ON o.active_gun_id=g.id ";
    String EQUIPMENT_COLUMNS = ", COUNT(DISTINCT d.id) AS device_count, COUNT(g.id) AS gun_count, " +
            "COUNT(CASE WHEN " + AVAILABLE + " THEN g.id END) AS available_gun_count, " +
            "MAX(CASE WHEN " + AVAILABLE + " THEN g.max_power_kw END) AS max_available_power_kw ";
    String CONNECTOR_COLUMNS = ", COUNT(CASE WHEN g.connector_type='AC' THEN g.id END) AS ac_count, " +
            "COUNT(CASE WHEN g.connector_type='AC' AND " + AVAILABLE + " THEN g.id END) AS ac_available, " +
            "COUNT(CASE WHEN g.connector_type='DC' THEN g.id END) AS dc_count, " +
            "COUNT(CASE WHEN g.connector_type='DC' AND " + AVAILABLE + " THEN g.id END) AS dc_available ";
    String EQUIPMENT_JOINS = ") s LEFT JOIN charge_device d ON d.station_id=s.id " +
            "LEFT JOIN charge_gun g ON g.device_id=d.id " + ORDER_OCCUPANCY + "GROUP BY " + STATION_COLUMNS;
    String FILTER = "<if test='filter.minimum > 0'> AND (SELECT COUNT(*) FROM charge_device d " +
            "JOIN charge_gun g ON g.device_id=d.id " + ORDER_OCCUPANCY +
            "WHERE d.station_id=s.id AND " + AVAILABLE + " AND g.max_power_kw &gt;= #{filter.power}) &gt;= #{filter.minimum} </if>";
    String REGION_FILTER = "<if test='filter.region != null'> AND (s.city=#{filter.region.label} " +
            "<if test='filter.region.descendants != null'> OR s.city LIKE #{filter.region.descendants} ESCAPE '!' </if>" +
            "<if test='!filter.region.legacyNames.isEmpty()'> OR s.city IN " +
            "<foreach collection='filter.region.legacyNames' item='name' open='(' separator=',' close=')'>#{name}</foreach></if>) </if>";

    @Select("<script>SELECT " + STATION_COLUMNS + EQUIPMENT_COLUMNS + "FROM (SELECT " + STATION_COLUMNS +
            PUBLIC_STATIONS + "AND s.id &gt; #{afterId} " + REGION_FILTER + FILTER + "ORDER BY s.id LIMIT #{limit}" +
            EQUIPMENT_JOINS + " ORDER BY s.id</script>")
    @ConstructorArgs({
        @Arg(column = "id", javaType = long.class, id = true),
        @Arg(column = "name", javaType = String.class),
        @Arg(column = "city", javaType = String.class),
        @Arg(column = "address", javaType = String.class),
        @Arg(column = "longitude", javaType = java.math.BigDecimal.class),
        @Arg(column = "latitude", javaType = java.math.BigDecimal.class),
        @Arg(column = "opening_hours", javaType = String.class),
        @Arg(column = "contact_phone", javaType = String.class),
        @Arg(column = "operating_status", javaType = String.class),
        @Arg(column = "device_count", javaType = long.class),
        @Arg(column = "gun_count", javaType = long.class),
        @Arg(column = "available_gun_count", javaType = long.class),
        @Arg(column = "max_available_power_kw", javaType = BigDecimal.class)
    })
    List<ListedStation> findPublicStations(@Param("afterId") long afterId, @Param("limit") int limit,
                                           @Param("filter") StationService.Filter filter);

    @Select("SELECT " + STATION_COLUMNS + EQUIPMENT_COLUMNS + CONNECTOR_COLUMNS + "FROM (SELECT " + STATION_COLUMNS +
            PUBLIC_STATIONS + "AND s.id=#{stationId}" + EQUIPMENT_JOINS)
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
        @Arg(column = "device_count", javaType = long.class),
        @Arg(column = "gun_count", javaType = long.class),
        @Arg(column = "available_gun_count", javaType = long.class),
        @Arg(column = "max_available_power_kw", javaType = BigDecimal.class),
        @Arg(column = "ac_count", javaType = long.class),
        @Arg(column = "ac_available", javaType = long.class),
        @Arg(column = "dc_count", javaType = long.class),
        @Arg(column = "dc_available", javaType = long.class)
    })
    PublicStationDetail findPublicDetail(@Param("stationId") long stationId);

    // 先按纬度缩小候选范围，再用球面距离筛选；经度跨日界线也能正确计算。
    @Select("<script>SELECT " + STATION_COLUMNS + EQUIPMENT_COLUMNS + ", s.distance_meters FROM (" +
            "SELECT * FROM (SELECT " + STATION_COLUMNS + ", 2 * #{earthRadius} * ASIN(SQRT(LEAST(1, " +
            "POWER(SIN(RADIANS(s.latitude - #{latitude}) / 2), 2) + " +
            "COS(RADIANS(#{latitude})) * COS(RADIANS(s.latitude)) * " +
            "POWER(SIN(RADIANS(s.longitude - #{longitude}) / 2), 2)))) AS distance_meters" + PUBLIC_STATIONS +
            "AND s.latitude BETWEEN -90 AND 90 AND s.latitude BETWEEN #{minLatitude} AND #{maxLatitude} " +
            "AND s.longitude BETWEEN -180 AND 180 " + REGION_FILTER + FILTER + ") nearby WHERE distance_meters &lt;= #{radius} " +
            "ORDER BY distance_meters, id LIMIT #{limit}" + EQUIPMENT_JOINS +
            ", s.distance_meters ORDER BY s.distance_meters, s.id</script>")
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
        @Arg(column = "device_count", javaType = long.class),
        @Arg(column = "gun_count", javaType = long.class),
        @Arg(column = "available_gun_count", javaType = long.class),
        @Arg(column = "max_available_power_kw", javaType = BigDecimal.class),
        @Arg(column = "distance_meters", javaType = double.class)
    })
    List<NearbyStation> findNearbyStations(@Param("longitude") BigDecimal longitude, @Param("latitude") BigDecimal latitude,
                                           @Param("minLatitude") double minLatitude, @Param("maxLatitude") double maxLatitude,
                                           @Param("earthRadius") double earthRadius, @Param("radius") int radius,
                                           @Param("limit") int limit, @Param("filter") StationService.Filter filter);
}
