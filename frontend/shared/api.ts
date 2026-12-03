import axios from "axios";

export interface Station {
  id: string;
  name: string;
  city: string;
  address: string;
  longitude: number | null;
  latitude: number | null;
  openingHours: string | null;
  contactPhone: string | null;
  operatingStatus: "OPEN" | "CLOSED";
}
export interface ListedStation extends Station {
  currentUnitRate?: number;
  availability: {
    deviceCount: number;
    gunCount: number;
    availableGunCount: number;
    maxAvailablePowerKw: number | null;
  };
}
export interface Page<T> {
  items: T[];
  nextAfterId: string | null;
}
export interface ResponseBody<T> {
  code: string;
  message: string;
  data: T;
}
export const api = axios.create({ baseURL: "/api/v1", timeout: 12000 });
export function errorText(error: unknown) {
  return axios.isAxiosError(error)
    ? error.response?.data?.message || "连接失败，请稍后重试"
    : "操作失败，请重试";
}

export interface AdminStation extends Station {
  tenantId: string;
  stationCode: string;
  published: boolean;
}
export interface Operator {
  id: string;
  name: string;
}
