package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationTariffAnalysis {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    StationTariffAnalysis(JdbcTemplate db, AdminStationService stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public enum TariffBand {
        PEAK("峰"), FLAT("平"), VALLEY("谷"), OTHER("未分类");

        final String label;
        TariffBand(String label) { this.label = label; }
    }

    public static class TariffFigures {
        @Schema(description = "已出账分段数，不是订单数")
        public long segmentCount;
        BigDecimal energy = BigDecimal.ZERO.setScale(3);
        BigDecimal electricity = BigDecimal.ZERO.setScale(7);
        BigDecimal service = BigDecimal.ZERO.setScale(7);

        @Schema(description = "已出账分段电量（kWh），精确至 3 位小数")
        public String getEnergyKwh() { return energy.toPlainString(); }

        @Schema(description = "历史分段电费原金额（元），未按单舍入，保留 7 位小数")
        public String getElectricityAmount() { return electricity.toPlainString(); }

        @Schema(description = "历史分段服务费原金额（元），未按单舍入，保留 7 位小数")
        public String getServiceAmount() { return service.toPlainString(); }

        @Schema(description = "分段电费和服务费之和（元），不含优惠、停车费、支付或退款")
        public String getGrossAmount() { return electricity.add(service).toPlainString(); }

        void add(long count, BigDecimal energy, BigDecimal electricity, BigDecimal service) {
            segmentCount += count;
            this.energy = this.energy.add(energy);
            this.electricity = this.electricity.add(electricity);
            this.service = this.service.add(service);
        }
    }

    public static class TariffBandFigures extends TariffFigures {
        public final TariffBand band;

        TariffBandFigures(TariffBand band) { this.band = band; }
    }

    public static class TariffAnalysisDay {
        public final LocalDate day;
        public final List<TariffBandFigures> bands = emptyBands();

        TariffAnalysisDay(LocalDate day) { this.day = day; }
    }

    public static class StationTariffReport {
        public final String stationId, stationName;
        public final LocalDate from, to;
        public final TariffFigures total = new TariffFigures();
        public final List<TariffBandFigures> bands = emptyBands();
        public final List<TariffAnalysisDay> days = new ArrayList<>();

        StationTariffReport(AdminStation station, LocalDate from, LocalDate to) {
            stationId = Long.toString(station.getId());
            stationName = station.getName();
            this.from = from;
            this.to = to;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new TariffAnalysisDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StationTariffReport report(long actor, long stationId, LocalDate from, LocalDate to) {
        return summarize(stations.equipmentStation(actor, stationId, false), from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long stationId, LocalDate from, LocalDate to) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        byte[] file = StationTariffWorkbook.write(summarize(station, from, to));
        operators.audit(actor, station.tenantId, stationId, "STATION_TARIFF_ANALYSIS_EXPORT", null, from + " ~ " + to);
        return file;
    }

    private StationTariffReport summarize(AdminStation station, LocalDate from, LocalDate to) {
        StationOperations.validateRange(from, to);
        StationTariffReport report = new StationTariffReport(station, from, to);
        List<Object> parameters = new ArrayList<>();
        int last = report.days.size() - 1;
        StringBuilder bucket = new StringBuilder(last == 0 ? "0" : "CASE");
        for (int index = 0; index < last; index++) {
            bucket.append(" WHEN o.ended_ms<? THEN ").append(index);
            parameters.add(midnight(report.days.get(index + 1).day));
        }
        if (last > 0) bucket.append(" ELSE ").append(last).append(" END");
        parameters.add(station.tenantId);
        parameters.add(station.getId());
        parameters.add(midnight(from));
        parameters.add(midnight(to.plusDays(1)));
        db.query("SELECT " + bucket + " AS day_bucket,"
                        + " CASE d.band WHEN 'PEAK' THEN 'PEAK' WHEN 'FLAT' THEN 'FLAT' WHEN 'VALLEY' THEN 'VALLEY' ELSE 'OTHER' END AS band_bucket,"
                        + " COUNT(*),SUM(d.end_kwh-d.start_kwh),SUM(d.electricity_amount),SUM(d.service_amount)"
                        + " FROM charge_order o JOIN charge_order_detail d ON d.order_no=o.order_no"
                        + " WHERE o.tenant_id=? AND o.station_id=? AND o.ended_ms>=? AND o.ended_ms<?"
                        + " GROUP BY day_bucket,band_bucket", row -> {
                    int band = TariffBand.valueOf(row.getString(2)).ordinal();
                    long count = row.getLong(3);
                    BigDecimal energy = row.getBigDecimal(4), electricity = row.getBigDecimal(5), service = row.getBigDecimal(6);
                    report.days.get(row.getInt(1)).bands.get(band).add(count, energy, electricity, service);
                    report.bands.get(band).add(count, energy, electricity, service);
                    report.total.add(count, energy, electricity, service);
                }, parameters.toArray());
        return report;
    }

    private static List<TariffBandFigures> emptyBands() {
        List<TariffBandFigures> bands = new ArrayList<>();
        for (TariffBand band : TariffBand.values()) bands.add(new TariffBandFigures(band));
        return bands;
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }
}
