export interface MemberPlan {
  id: string;
  tenantId: string;
  operatorName: string;
  name: string;
  price: string;
  durationDays: number;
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
  benefits: string;
  price: string;
  durationDays: number;
  state: "CREATED" | "PENDING" | "PAID" | "CLOSED";
  createdAt: number;
  startsAt: number | null;
  endsAt: number | null;
  tradeNo: string | null;
}
