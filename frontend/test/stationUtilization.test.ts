import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import StationUtilizationPage from "../admin/src/StationUtilizationPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/device-utilization";
const empty = { capacityMs: 0, occupiedMs: 0, utilizationPercent: null };
const used = { capacityMs: 43200000, occupiedMs: 5400000, utilizationPercent: "12.50" };
const criteria = { from: "2024-02-29", to: "2024-03-02" };
const report = {
  stationId: "12", stationName: "滨江站", ...criteria, asOfMs: Date.parse("2024-03-01T12:00:00+08:00"),
  total: { ...used, capacityMs: 86400000, utilizationPercent: "6.25" },
  days: [{ ...used, day: "2024-02-29" }, { ...used, day: "2024-03-01", occupiedMs: 0, utilizationPercent: "0.00" }, { ...empty, day: "2024-03-02" }],
  devices: [{ ...used, deviceId: "22", deviceCode: "DEMO-01", deviceName: "直流桩", gunCount: 1 }],
};

let view: VueWrapper;
function openReport(data = report) {
  api.get.mockResolvedValueOnce({ data: { data } });
  view = mount(StationUtilizationPage, { props: { stationId: "12" } });
  return flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("renders weighted station capacity, daily zero vs unavailable and per-device figures", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("滨江站");
  expect(view.text()).toContain("2024-03-01 12:00:00");
  expect(view.get("dl").text()).toContain("6.25%");
  expect(view.get("dl").text()).toContain("1.50");
  expect(view.get('li[title="2024-02-29：12.50%"] .bar span').attributes("style")).toBe("width: 12.5%;");
  expect(view.get('li[title="2024-03-01：0.00%"] .bar span').exists()).toBe(true);
  expect(view.get('li[title="2024-03-02：无登记时长"]').find(".bar span").exists()).toBe(false);
  expect(view.get("tbody tr").text()).toContain("DEMO-01");
});

it("rejects an oversized range and can refresh a station with no equipment", async () => {
  await openReport();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(criteria.from);
  await to.setValue("2024-04-01");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  api.get.mockResolvedValueOnce({ data: { data: { ...report, total: empty, devices: [] } } });
  await to.setValue(criteria.to);
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([base, expect.objectContaining({ params: criteria })]);
  expect(view.get("dl").text()).toContain("无登记时长");
  expect(view.text()).toContain("暂无登记设备");
});

it("exports the displayed period even if the form changed", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:utilization"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-20");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: criteria, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("站点设备利用率-12-2024-02-29-2024-03-02.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:utilization");
});
