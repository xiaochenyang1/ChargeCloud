import type { CurrentPrice } from "./pricing";

export interface Device {
  lastHeartbeatAt: string | null;
  id: string;
  stationId: string;
  deviceCode: string;
  name: string;
  model: string | null;
  manufacturer: string | null;
  connectionStatus: string;
}
export interface GunDetails {
  gunNo: string;
  connectorType: "AC" | "DC";
  maxPowerKw: number;
  gunStatus: string;
}
export interface Gun extends GunDetails {
  activeOrderState: string | null;
  id: string;
  deviceId: string;
  qrToken: string;
}
export interface ScannedGun extends GunDetails {
  occupied: boolean;
  currentPrice: CurrentPrice | null;
  stationName: string;
  address: string;
  deviceCode: string;
  connectionStatus: string;
}
export function gunType(type: GunDetails["connectorType"]) {
  return type === "DC" ? "直流快充" : "交流慢充";
}
export function connectionLabel(status: string) {
  return status === "ONLINE"
    ? "在线"
    : status === "OFFLINE"
      ? "离线"
      : "待确认";
}
export function gunLabel(status: string) {
  const labels: Record<string, string> = {
    UNKNOWN: "待设备上报",
    IDLE: "空闲",
    CHARGING: "充电中",
    FAULT: "故障",
  };
  return labels[status] || "待确认";
}

// A freshly registered item may already be visible when its server page arrives.
export function appendEquipmentPage<T extends { id: string }>(
  current: T[],
  incoming: T[],
) {
  const seen = new Set(current.map((item) => item.id));
  return current.concat(incoming.filter((item) => !seen.has(item.id)));
}
