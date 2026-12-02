package com.starcharge.server.common;

public final class ChargingOrderEvents {
    private ChargingOrderEvents() {}

    public static String forOwner(boolean tenantScoped) {
        String scope = " WHERE o.owner_id=:owner" + (tenantScoped ? " AND o.tenant_id=:tenant" : "");
        return "SELECT o.started_ms AS event_ms,'CHARGING_STARTED' AS kind,o.id AS source_id,"
                + " o.order_no AS reference_no,o.station_name AS subject,NULL AS amount FROM charge_order o"
                + scope + " AND o.started_ms IS NOT NULL"
                + " UNION ALL SELECT o.ended_ms,'CHARGING_ENDED',o.id,o.order_no,o.station_name,NULL FROM charge_order o"
                + scope + " AND o.started_ms IS NOT NULL AND o.ended_ms IS NOT NULL"
                + " UNION ALL SELECT r.recorded_ms,'PAYMENT',p.id,o.order_no,o.station_name,r.amount"
                + " FROM charge_order o JOIN payment_record r ON r.order_no=o.order_no AND r.tenant_id=o.tenant_id"
                + " JOIN payment_order p ON p.payment_no=r.payment_no" + scope
                + " UNION ALL SELECT r.recorded_ms,'REFUND',f.id,o.order_no,o.station_name,r.amount"
                + " FROM charge_order o JOIN refund_order f ON f.order_no=o.order_no AND f.tenant_id=o.tenant_id"
                + " JOIN refund_record r ON r.refund_no=f.refund_no AND r.payment_no=f.payment_no AND r.tenant_id=f.tenant_id"
                + scope;
    }
}
