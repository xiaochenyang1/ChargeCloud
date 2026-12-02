import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import StationOperationsPage from "../admin/src/StationOperationsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/operations";
const zero = { createdOrders: 0, billedOrders: 0, energyKwh: "0.000", paidAmount: "0.00", refundedAmount: "0.00", netAmount: "0.00", alarms: 0, faultAlarms: 0 };
const figures = { ...zero, createdOrders: 2, billedOrders: 1, energyKwh: "1.234", paidAmount: "1543210987654321.23", netAmount: "1543210987654321.23", alarms: 1 };
const report = { stationId: "12", stationName: "滨江站", from: "2024-02-28", to: "2024-02-29", total: figures,
  days: [{ ...figures, day: "2024-02-28" }, { ...zero, day: "2024-02-29" }] };
const response = { data: { data: report } };

let view: VueWrapper;
beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows exact financial values and empty days and changes the chart metric", async () => {
  api.get.mockResolvedValueOnce(response).mockResolvedValueOnce(response);
  view = mount(StationOperationsPage, { props: { stationId: "12" } });
  await flushPromises();
  expect(view.get("h1").text()).toContain("滨江站");
  expect(view.get("dl").text()).toContain("1543210987654321.23");
  expect(view.findAll("tbody tr")).toHaveLength(2);
  expect(view.findAll("tbody tr")[1].text()).toContain("0.000");
  expect(view.get('li[title="2024-02-28：2"]').exists()).toBe(true);
  await view.get("select").setValue("alarms");
  expect(view.get('ol[aria-label="新发告警数每日趋势"]').find('li[title="2024-02-28：1"]').exists()).toBe(true);
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue("2024-02-28");
  await to.setValue("2024-04-01");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  await to.setValue("2024-02-29");
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([base, expect.objectContaining({ params: { from: report.from, to: report.to } })]);
});

it("downloads the displayed report range even if the date inputs were edited", async () => {
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce(response).mockResolvedValueOnce({ data: file });
  view = mount(StationOperationsPage, { props: { stationId: "12" } });
  await flushPromises();
  const createObjectURL = vi.fn().mockReturnValue("blob:station-report"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-20");
  await view.findAll("button").find(button => button.text().includes("导出本区间"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({
    params: { from: report.from, to: report.to }, responseType: "blob",
  })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("站点运营统计-12-2024-02-28-2024-02-29.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:station-report");
});

it("opens the station report on the date range selected in the dashboard", async () => {
  api.get.mockResolvedValueOnce(response);
  view = mount(StationOperationsPage, { props: { stationId: "12", from: report.from, to: report.to } });
  await flushPromises();
  expect(api.get).toHaveBeenCalledWith(base, expect.objectContaining({ params: { from: report.from, to: report.to } }));
});
