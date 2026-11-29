import type { Band } from "./pricing";
export interface BillLine {
  fromAt: number;
  untilAt: number;
  band: Band;
  startKwh: number;
  endKwh: number;
  electricityRate: number;
  serviceRate: number;
  electricityAmount: number;
  serviceAmount: number;
}
export interface Bill {
  billNo: string;
  couponName: string | null;
  paymentNo: string | null;
  tradeNo: string | null;
  recordedAt: number | null;
  createdAt: number;
  energyKwh: number;
  electricityFee: number;
  serviceFee: number;
  parkingFee: number;
  discountAmount: number;
  payable: number;
  lines: BillLine[];
}
export interface BillingOrder {
  id: string;
  orderNo: string;
  stationName: string;
  deviceCode: string;
  gunNo: string;
  state: string;
  issue: string | null;
  reviewKind: EvidenceKind | null;
  reviewAt: number | null;
  startedAt: number | null;
  endedAt: number | null;
  startKwh: number | null;
  endKwh: number | null;
}
export interface BillDetail {
  order: BillingOrder;
  bill: Bill | null;
}
export const evidenceKinds = {
  START: "起始表底",
  END: "最终表底",
  READING: "采样或分界读数",
  EXCLUDE: "排除错误采样",
};
export type EvidenceKind = keyof typeof evidenceKinds;
export interface BillReview {
  detail: BillDetail;
  canReview: boolean;
  history: {
    kind: EvidenceKind;
    at: number;
    meterKwh: number | null;
    reviewer: string;
    sourceNote: string;
    createdAt: number;
  }[];
}

export interface RefundItem {
  refundNo: string;
  orderNo: string;
  state: "REQUESTED" | "REJECTED" | "PROCESSING" | "REFUNDED";
  amount: number;
  reason: string;
  reviewNote: string | null;
  lastIssue: string | null;
  createdAt: number;
  recordedAt: number | null;
}
export interface RefundPage {
  items: RefundItem[];
  nextBeforeId: string | null;
}
export interface RefundHistory extends RefundPage {
  paid: number;
  available: number;
  refunded: number;
  reserved: number;
}
