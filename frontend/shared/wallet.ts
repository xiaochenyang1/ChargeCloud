export interface WalletTotals {
  paid: string;
  discounted: string;
  refunded: string;
  netPaid: string;
}

export interface MemberSpending {
  summary: WalletTotals;
  chargingPaid: string;
  membershipPaid: string;
  chargingCount: number;
  membershipCount: number;
  refundCount: number;
}
