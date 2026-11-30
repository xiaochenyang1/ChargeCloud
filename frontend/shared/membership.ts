import {
  couponLabel,
  couponThreshold,
  type BenefitDraft,
  type CouponBenefit,
} from "./couponCampaigns";

export interface GiftCoupon extends CouponBenefit {
  stationId: string;
  stationName: string;
  name: string;
  minimumAmount: string;
  validDays: number;
}

export interface GiftCouponDraft extends BenefitDraft {
  stationId: string;
  name: string;
  minimumAmount: string;
  validDays: string;
}

export function giftDraft(coupon?: GiftCoupon | null): GiftCouponDraft {
  return {
    stationId: coupon?.stationId ?? "",
    name: coupon?.name ?? "",
    couponType: coupon?.couponType ?? "FIXED",
    amount: String(coupon?.amount ?? ""),
    payPercent: String(coupon?.payPercent ?? ""),
    minimumAmount: coupon?.minimumAmount ?? "0.00",
    validDays: String(coupon?.validDays ?? 7),
  };
}

export function giftCouponLabel(coupon: GiftCoupon) {
  return `${coupon.name}（${couponLabel(coupon)}） · 仅限${coupon.stationName} · ${couponThreshold(coupon.minimumAmount)} · 发券后 ${coupon.validDays} 天有效`;
}

export function membershipNumber(value: unknown) {
  return typeof value === "string" && /^M[0-9a-f]{32}$/.test(value)
    ? value
    : undefined;
}

export interface MemberPlan {
  id: string;
  tenantId: string;
  operatorName: string;
  name: string;
  price: string;
  durationDays: number;
  giftPoints: number;
  giftCoupon: GiftCoupon | null;
  giftCouponStationAvailable: boolean | null;
  benefits: string;
  revision: number;
  published: boolean;
}

export interface MemberPurchase {
  purchaseNo: string;
  tenantId: string;
  operatorName: string;
  planName: string;
  planRevision: number;
  giftPoints: number;
  giftCoupon: GiftCoupon | null;
  benefits: string;
  price: string;
  durationDays: number;
  state: "CREATED" | "PENDING" | "PAID" | "CLOSED";
  createdAt: number;
  startsAt: number | null;
  endsAt: number | null;
  tradeNo: string | null;
}
