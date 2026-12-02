package com.starcharge.server.station;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.AdminProblem;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class StationRegions {
    private static final String SEPARATOR = " / ";
    private final Map<String, Region> regions;

    StationRegions(ObjectMapper json) throws IOException {
        Map<String, List<String>> index;
        try (InputStream input = new ClassPathResource("station-regions.json").getInputStream()) {
            index = json.readValue(input, new TypeReference<LinkedHashMap<String, List<String>>>() {});
        }
        Map<String, Region> catalog = new HashMap<>();
        Map<String, List<Region>> cityAliases = new HashMap<>();
        index.forEach((code, row) -> {
            String name = row.get(0);
            Region parent = row.size() == 1 ? null : catalog.get(row.get(1));
            if (row.size() == 2 && parent == null) throw new IllegalStateException("区划缺少上级：" + code);
            Region region = new Region(name, parent);
            catalog.put(code, region);
            if (parent != null && parent.parent == null) {
                cityAliases.computeIfAbsent(name, key -> new ArrayList<>()).add(region);
                if (name.endsWith("市")) {
                    cityAliases.computeIfAbsent(name.substring(0, name.length() - 1), key -> new ArrayList<>()).add(region);
                }
            }
        });
        cityAliases.forEach((alias, matches) -> {
            if (matches.size() != 1) return;
            Region city = matches.get(0);
            city.legacyNames.add(alias);
            city.parent.legacyNames.add(alias);
        });
        regions = Collections.unmodifiableMap(catalog);
    }

    Region find(String code) {
        if (code == null) return null;
        Region region = regions.get(code);
        if (region == null) throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "所选区划编号无效");
        return region;
    }

    static final class Region {
        final String label;
        final String descendants;
        final List<String> legacyNames = new ArrayList<>();
        private final Region parent;

        private Region(String name, Region parent) {
            this.parent = parent;
            boolean city = parent != null && parent.parent == null;
            label = parent == null || (city && parent.label.equals(name)) ? name : parent.label + SEPARATOR + name;
            descendants = parent == null || city
                    ? label.replace("!", "!!").replace("%", "!%").replace("_", "!_") + SEPARATOR + "%" : null;
        }
    }
}
