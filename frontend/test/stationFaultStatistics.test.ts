import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import StationFaultStatisticsPage from "../admin/src/StationFaultStatisticsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/fault-statistics";
const period = { from: "2024-02-29", to: "2024-03-01" };
const empty = { openedAlarms: 0, recoveredAlarms: 0, verifiedTimeouts: 0, acceptedTickets: 0 };
const total = { ...empty, recoveredAlarms: 1, verifiedTimeouts: 2, acceptedTickets: 1 };
const report = { stationId: "12", stationName: "测试站", ...period, total,
  kinds: [{ kind: "OFFLINE", ...empty, recoveredAlarms: 1 }, { kind: "START_TIMEOUT", ...empty, verifiedTimeouts: 2 }],
  days: [{ day: period.from, ...empty }, { day: period.to, ...total }],
};

let view: VueWrapper;
async function openReport() {
  api.get.mockResolvedValueOnce({ data: { data: report } });
  view = mount(StationFaultStatisticsPage, { props: { stationId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows recovery and acceptance without new alarms and switches the chart", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("测试站");
  expect(view.get("dl").text()).toContain("告警发生0");
  expect(view.get("dl").text()).toContain("设备或枪恢复1");
  expect(view.get("dl").text()).toContain("工单验收通过1");
  expect(view.text()).not.toContain("该区间没有相关事件");
  expect(view.get('[aria-label="按告警类型汇总"]').text()).toContain("启动超时");
  await view.get("select").setValue("verifiedTimeouts");
  const points = view.findAll('ul[aria-label="每日启停超时核实"] li');
  expect(points[0].get(":scope > span:last-child").text()).toBe("0");
  expect(points[1].get(":scope > span:last-child").text()).toBe("2");
});

it("validates the range and clears the old report when station changes", async () => {
  await openReport();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(period.from);
  await to.setValue("2024-03-31");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  await to.setValue(period.to);
  api.get.mockResolvedValueOnce({ data: { data: { ...report, stationId: "34", stationName: "另一个站", total: empty } } });
  await view.setProps({ stationId: "34" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  expect(api.get.mock.calls[1]).toEqual(["/admin/stations/34/fault-statistics", expect.objectContaining({ params: period })]);
  expect(view.get("h1").text()).toContain("另一个站");
  expect(view.text()).not.toContain("测试站");
  expect(view.text()).toContain("该区间没有相关事件");
});

it("exports the displayed date filter rather than unsubmitted dates", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:fault-statistics"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-28");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: period, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("站点设备故障统计-12-2024-02-29-2024-03-01.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:fault-statistics");
});
