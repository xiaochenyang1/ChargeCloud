package com.starcharge.server.station;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(name = "StationPageListedStation")
public class StationDirectoryPage extends StationPage<ListedStation> {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "按价格排序时的下一页 priceCursor；默认排序或末页省略")
    public final String nextPriceCursor;

    private StationDirectoryPage(List<ListedStation> items, Long nextAfterId, String nextPriceCursor) {
        super(items, nextAfterId);
        this.nextPriceCursor = nextPriceCursor;
    }

    static StationDirectoryPage from(List<ListedStation> rows, int size, StationPriceOrder priceOrder) {
        if (rows.size() <= size) return new StationDirectoryPage(rows, null, null);
        ListedStation last = rows.get(size - 1);
        return new StationDirectoryPage(rows.subList(0, size), priceOrder == null ? last.getId() : null,
                priceOrder == null ? null : priceOrder.cursorAfter(last));
    }
}
