import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import StationTariffAnalysisPage from "../admin/src/StationTariffAnalysisPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/tariff-analysis";
const period = { from: "2024-09-01", to: "2024-09-02" };
const zero = { segmentCount: 0, energyKwh: "0.000", electricityAmount: "0.0000000", serviceAmount: "0.0000000", grossAmount: "0.0000000" };
const peak = { band: "PEAK", segmentCount: 1, energyKwh: "1.000", electricityAmount: "0.0001001", serviceAmount: "0.0000000", grossAmount: "0.0001001" };
const other = { band: "OTHER", ...zero };
const valley = { band: "VALLEY", segmentCount: 1, energyKwh: "0.250", electricityAmount: "0.0000000", serviceAmount: "0.0001002", grossAmount: "0.0001002" };
const flat = { band: "FLAT", ...zero };
const bands = [peak, flat, valley, other];
const report = { stationId: "12", stationName: "滨江站", ...period,
  total: { segmentCount: 2, energyKwh: "1.250", electricityAmount: "0.0001001", serviceAmount: "0.0001002", grossAmount: "0.0002003" },
  bands,
  days: [{ day: period.from, bands: [peak, flat, { ...valley, ...zero }, other] },
    { day: period.to, bands: [{ ...peak, ...zero }, flat, valley, other] }],
};

let view: VueWrapper;
async function openReport() {
  api.get.mockResolvedValueOnce({ data: { data: report } });
  view = mount(StationTariffAnalysisPage, { props: { stationId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows precise amounts and switches the chart measure and daily band", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("滨江站");
  expect(view.get("tfoot").text()).toContain("0.0002003");
  expect(view.get("ul").text()).toContain("0.250");
  expect(view.get("ul li:last-child").text()).toContain("未分类");
  const [metric, daily] = view.findAll("select");
  await metric.setValue("grossAmount");
  expect(view.get('ul[aria-label="各时段分段原金额（元）"]').text()).toContain("0.0001002");
  const rows = () => view.findAll('[aria-label="每日时段明细表"] tbody tr');
  expect(rows()[0].text()).toContain("0.0001001");
  await daily.setValue("VALLEY");
  expect(rows()[0].text()).toContain("0.0000000");
  expect(rows()[1].text()).toContain("0.0001002");
});

it("validates a date range and displays an empty interval", async () => {
  await openReport();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(period.from);
  await to.setValue("2024-10-02");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  api.get.mockResolvedValueOnce({ data: { data: { ...report, total: zero, bands: bands.map(row => ({ ...row, ...zero })), days: [] } } });
  await to.setValue(period.to);
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([base, expect.objectContaining({ params: period })]);
  expect(view.text()).toContain("该区间无已出账分段");
});

it("exports the displayed period and all bands regardless of the UI band filter", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:tariff"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-08-30");
  await view.findAll("select")[1].setValue("VALLEY");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: period, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("站点峰谷时段分析-12-2024-09-01-2024-09-02.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:tariff");
});
