export const bandLabels = { PEAK: "峰时", FLAT: "平时", VALLEY: "谷时" };
export type Band = keyof typeof bandLabels;

export interface CurrentPrice {
  versionNo: number;
  band: Band;
  electricityRate: number;
  serviceRate: number;
  quotedAt: string;
}
export const priceStates = {
  DRAFT: "草稿",
  SCHEDULED: "待生效",
  ACTIVE: "生效中",
  SUPERSEDED: "历史版本",
};
export interface PriceVersion {
  id: string;
  name: string;
  state: keyof typeof priceStates;
  revision: number;
  versionNo: number | null;
  effectiveAt: string | null;
}
export interface PricePeriod {
  specialDate: string | null;
  startTime: string;
  band: Band;
  electricityRate: number;
  serviceRate: number;
}
export interface PriceDetail {
  version: PriceVersion;
  periods: PricePeriod[];
}
