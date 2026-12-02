export interface OperationsRange { from: string; to: string }

const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const dayMs = 86400000;

export function validOperationsRange({ from, to }: OperationsRange): boolean {
  const matchesDate = (value: string) => {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith("0000-")) return false;
    const timestamp = Date.parse(value);
    return Number.isFinite(timestamp) && new Date(timestamp).toISOString().slice(0, 10) === value;
  };
  if (!matchesDate(from) || !matchesDate(to)) return false;
  const span = (Date.parse(to) - Date.parse(from)) / dayMs;
  return span >= 0 && span < 31;
}

export function operationsRange(from?: unknown, to?: unknown, days = 7): OperationsRange {
  if (typeof from === "string" && typeof to === "string" && validOperationsRange({ from, to })) return { from, to };
  const today = beijing.format(Date.now());
  const first = new Date(Date.parse(today) - (days - 1) * dayMs).toISOString().slice(0, 10);
  return { from: first, to: today };
}
