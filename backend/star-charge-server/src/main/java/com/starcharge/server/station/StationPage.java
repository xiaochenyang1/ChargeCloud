package com.starcharge.server.station;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public class StationPage<T extends PublicStation> {
    private final List<T> items;
    private final Long nextAfterId;

    public StationPage(List<T> items, Long nextAfterId) {
        this.items = items;
        this.nextAfterId = nextAfterId;
    }

    public static <T extends PublicStation> StationPage<T> from(List<T> rows, int size) {
        if (rows.size() <= size) {
            return new StationPage<>(rows, null);
        }
        return new StationPage<>(rows.subList(0, size), rows.get(size - 1).getId());
    }

    public List<T> getItems() {
        return items;
    }

    @JsonFormat(shape = JsonFormat.Shape.STRING)
    @Schema(type = "string", nullable = true, description = "下一页的 afterId，末页为空")
    public Long getNextAfterId() {
        return nextAfterId;
    }
}
