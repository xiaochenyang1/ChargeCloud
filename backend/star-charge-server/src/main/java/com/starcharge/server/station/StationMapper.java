package com.starcharge.server.station;

import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface StationMapper {
    @Select("SELECT s.id, s.name, s.city, s.address FROM charge_station s " +
            "JOIN operator_tenant t ON t.id = s.tenant_id " +
            "WHERE s.published = TRUE AND t.enabled = TRUE AND s.id > #{afterId} " +
            "ORDER BY s.id LIMIT #{limit}")
    @ConstructorArgs({
        @Arg(column = "id", javaType = long.class, id = true),
        @Arg(column = "name", javaType = String.class),
        @Arg(column = "city", javaType = String.class),
        @Arg(column = "address", javaType = String.class)
    })
    List<PublicStation> findPublicStations(@Param("afterId") long afterId, @Param("limit") int limit);
}
