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
