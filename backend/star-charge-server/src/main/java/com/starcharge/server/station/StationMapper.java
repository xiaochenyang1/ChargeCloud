package com.starcharge.server.station;

import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface StationMapper {
    String PUBLIC_STATIONS = " FROM charge_station s JOIN operator_tenant t ON t.id=s.tenant_id " +
            "WHERE s.published=TRUE AND s.operating_status='OPEN' AND t.enabled=TRUE ";

    @Select("SELECT s.id, s.name, s.city, s.address, s.longitude, s.latitude, s.opening_hours, s.contact_phone, s.operating_status" + PUBLIC_STATIONS + "AND s.id > #{afterId} " +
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
}
