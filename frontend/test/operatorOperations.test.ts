import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, RouterLinkStub, type VueWrapper } from "@vue/test-utils";
import OperatorOperationsPage from "../admin/src/OperatorOperationsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/21/operations";
const longAmount = "1543210987654321.23";
const figures = { createdOrders: 3, billedOrders: 1, energyKwh: "1.234", paidAmount: longAmount,
  refundedAmount: "0.00", netAmount: longAmount, alarms: 1, faultAlarms: 0 };
const criteria = { from: "2024-02-28", to: "2024-02-29", metric: "NET_AMOUNT", limit: 1 };
const report = { tenantId: "21", operatorName: "示例运营商", ...criteria, stationCount: 3, total: figures,
  ranking: [{ ...figures, stationId: "9007199254740993", stationName: "滨江站", rank: 1 }] };
const response = { data: { data: report } };

let view: VueWrapper;
function openReport() {
  view = mount(OperatorOperationsPage, { props: { tenantId: "21" }, global: { stubs: { RouterLink: RouterLinkStub } } });
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("renders all-station totals, preserves decimals and links ranked stations", async () => {
  api.get.mockResolvedValueOnce(response);
  openReport();
  await flushPromises();
  expect(view.get("h1").text()).toContain("示例运营商");
  expect(view.text()).toContain("共 3 个站点");
  expect(view.get("dl").text()).toContain(longAmount);
  expect(view.findAll("tbody tr")).toHaveLength(1);
  expect(view.get("tbody tr").text()).toContain(longAmount);
  expect(view.getComponent(RouterLinkStub).props("to")).toBe("/stations/9007199254740993/operations");
});

it("validates dates and the top-N limit and refreshes the selected ranking", async () => {
  const updated = { ...criteria, metric: "ENERGY_KWH", limit: 5 };
  api.get.mockResolvedValueOnce(response).mockResolvedValueOnce({ data: { data: { ...report, ...updated } } });
  openReport();
  await flushPromises();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(criteria.from);
  await to.setValue("2024-04-01");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  await to.setValue(criteria.to);
  await view.get('input[type="number"]').setValue("101");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("1 至 100");
  expect(api.get).toHaveBeenCalledTimes(1);
  await view.get("select").setValue(updated.metric);
  await view.get('input[type="number"]').setValue("5");
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([base, expect.objectContaining({ params: updated })]);
  expect(view.text()).toContain("站点排行 · 已出账电量");
});

it("downloads the displayed filters rather than unsubmitted form edits", async () => {
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce(response).mockResolvedValueOnce({ data: file });
  openReport();
  await flushPromises();
  const createObjectURL = vi.fn().mockReturnValue("blob:operator-report"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-20");
  await view.get("select").setValue("ALARMS");
  await view.get('input[type="number"]').setValue("9");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: criteria, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("多站运营统计-21-2024-02-28-2024-02-29.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:operator-report");
});
