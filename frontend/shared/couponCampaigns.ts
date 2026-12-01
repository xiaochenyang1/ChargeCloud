export type CouponType = "FIXED" | "DISCOUNT";

export interface CouponBenefit {
  couponType: CouponType;
  payPercent: number | null;
  amount: string | number | null;
}

export interface BenefitDraft {
  couponType: CouponType;
  amount: string;
  payPercent: string;
}

export function couponRequest<T extends BenefitDraft>({
  amount,
  payPercent,
  ...terms
}: T) {
  return terms.couponType === "DISCOUNT"
    ? { ...terms, payPercent: Number(payPercent) }
    : { ...terms, amount };
}

export function restoreCouponDraft<
  T extends BenefitDraft & { requestId: string },
>(key: string, defaults: T): T {
  try {
    const draft = JSON.parse(sessionStorage.getItem(key) || "null");
    if (typeof draft?.requestId === "string" && draft.requestId)
      return {
        ...defaults,
        ...draft,
        payPercent: String(draft.payPercent ?? defaults.payPercent),
      };
  } catch {}
  return defaults;
}

export function couponLabel(benefit: CouponBenefit) {
  if (benefit.couponType === "DISCOUNT" && benefit.payPercent != null)
    return `${benefit.payPercent / 10} 折`;
  if (benefit.amount == null) return "—";
  return `¥${typeof benefit.amount === "number" ? benefit.amount.toFixed(2) : benefit.amount}`;
}

export interface CouponCampaign extends CouponBenefit {
  id: string;
  stationName: string;
  operatorName: string;
  name: string;
  amount: string | null;
  minimumAmount: string;
  validDays: number;
  quantity: number;
  remaining: number;
  claimUntil: number;
  closed: boolean;
  benefitRevision: number;
  minLevelRank: number | null;
}

export interface LevelOffer extends CouponCampaign {
  minLevelName: string;
  status: "AVAILABLE" | "LEVEL_REQUIRED" | "CLAIMED" | "SOLD_OUT";
}

export interface CouponPage<T> {
  items: T[];
  nextBeforeId: string | null;
}

export function couponThreshold(minimum: string) {
  return minimum === "0.00" ? "无最低消费" : `满 ${minimum} 元可用`;
}
