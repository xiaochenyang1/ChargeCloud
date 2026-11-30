export interface MembershipLevel {
  rank: number;
  name: string;
  minGrowth: number;
  description: string;
}

export interface LevelGuide {
  tenantId: string;
  operatorName: string;
  revision: number;
  publishedAt: number | null;
  levels: MembershipLevel[];
}
