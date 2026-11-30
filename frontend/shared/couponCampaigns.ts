export interface CouponCampaign {
  id: string;
  stationName: string;
  operatorName: string;
  name: string;
  amount: string;
  minimumAmount: string;
  validDays: number;
  quantity: number;
  remaining: number;
  claimUntil: number;
  closed: boolean;
}

export interface CouponPage<T> {
  items: T[];
  nextBeforeId: string | null;
}

export function couponThreshold(minimum: string) {
  return minimum === "0.00" ? "无最低消费" : `满 ${minimum} 元可用`;
}
