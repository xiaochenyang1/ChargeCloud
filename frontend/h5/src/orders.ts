import type { Band } from "../../shared/pricing";
export const ownerTokenKey = "star-charge-owner-token";
export function ownerHeaders() {
  return { Authorization: `Bearer ${sessionStorage.getItem(ownerTokenKey)}` };
}
export const states = {
  PENDING_START: "待启动",
  VERIFYING: "待核实",
  STOPPING: "停止中",
  CHARGING: "充电中",
  CANCELLED: "已取消",
  PENDING_PAYMENT: "待支付",
  COMPLETED: "已完成",
  AWAITING_REVIEW: "待核账",
};
export interface Order {
  id: string;
  orderNo: string;
  stationName: string;
  deviceCode: string;
  gunNo: string;
  state: keyof typeof states;
  reason: string | null;
  band: Band;
  versionNo: number;
  electricityRate: number;
  serviceRate: number;
  createdAt: number;
  startedAt: number | null;
  startMeterKwh: number | null;
  stopRequestedAt: number | null;
  stopAcknowledged: boolean;
  endedAt: number | null;
  endMeterKwh: number | null;
  acknowledged: boolean;
}
export interface StartRequest {
  gunToken: string;
  requestId: string;
  band: Band;
  versionNo: number;
  electricityRate: number;
  serviceRate: number;
}
export { requestId } from "../../shared/requestId";
