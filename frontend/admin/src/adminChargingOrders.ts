export const orderStates: Record<string, string> = {
  PENDING_START: "待启动", VERIFYING: "待核实", CHARGING: "充电中", STOPPING: "停止中",
  CANCELLED: "已取消", AWAITING_REVIEW: "待核账", PENDING_PAYMENT: "待支付", COMPLETED: "已完成",
};
export const paymentStates: Record<string, string> = {
  UNBILLED: "未出账", FREE: "无需付款", UNPAID: "未付款", PENDING: "渠道待确认", PAID: "已入账",
};
export interface AdminChargingOrder {
  id: string; orderNo: string; stationId: string; stationName: string; ownerId: string; deviceCode: string; gunNo: string;
  state: string; paymentState: string; createdAt: number; startedAt: number | null; endedAt: number | null;
  billNo: string | null; energyKwh: string | null; payable: string | null; paidAmount: string | null;
}
export interface AdminChargingOrderPage { items: AdminChargingOrder[]; nextBeforeId: string | null }

const dateTime = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai", dateStyle: "short", timeStyle: "medium" });
export const orderTime = (value: number | null) => value === null ? "—" : dateTime.format(value);
