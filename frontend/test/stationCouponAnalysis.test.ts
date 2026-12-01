import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import StationCouponAnalysisPage from "../admin/src/StationCouponAnalysisPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/coupon-analysis";
const period = { from: "2024-03-02", to: "2024-03-03" };
const empty = { issuedCount: 0, redeemedCount: 0, discountAmount: "0.00", issuedRedeemedCount: 0, issuedRedemptionPercent: null };
const used = { issuedCount: 2, redeemedCount: 1, discountAmount: "3.34", issuedRedeemedCount: 1, issuedRedemptionPercent: "50.00" };
const report = { stationId: "12", stationName: "滨江站", ...period, total: used,
  sources: [{ source: "CAMPAIGN", ...used }, { source: "MANUAL", ...empty }],
  days: [{ day: period.from, ...used }, { day: period.to, ...empty }],
};

let view: VueWrapper;
async function openReport() {
  api.get.mockResolvedValueOnce({ data: { data: report } });
  view = mount(StationCouponAnalysisPage, { props: { stationId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows amounts and cohort percentages separately and switches the daily chart", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("滨江站");
  expect(view.get("tfoot").text()).toContain("50.00%");
  expect(view.get('[aria-label="渠道汇总表"] tbody').text()).toContain("活动领取（含等级）");
  expect(view.get('[aria-label="每日明细表"] tbody tr:last-child').text()).toContain("—");
  await view.get("select").setValue("discountAmount");
  expect(view.get('ul[aria-label="每日账单优惠（元）"] li:first-child').text()).toContain("3.34");
});

it("rejects oversized periods and displays a valid empty result", async () => {
  await openReport();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(period.from);
  await to.setValue("2024-04-02");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  api.get.mockResolvedValueOnce({ data: { data: { ...report, total: empty, sources: [], days: [] } } });
  await to.setValue(period.to);
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([base, expect.objectContaining({ params: period })]);
  expect(view.text()).toContain("该区间无到账或核销记录");
});

it("exports the displayed period instead of the edited date inputs", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:coupon-report"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-29");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: period, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("站点优惠券使用分析-12-2024-03-02-2024-03-03.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:coupon-report");
});

it("clears old data and loads the new station on a route change", async () => {
  await openReport();
  api.get.mockResolvedValueOnce({ data: { data: { ...report, stationId: "34", stationName: "新站" } } });
  await view.setProps({ stationId: "34" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  expect(api.get.mock.calls[1][0]).toBe("/admin/stations/34/coupon-analysis");
  expect(view.get("h1").text()).toContain("新站");
  expect(view.text()).not.toContain("滨江站");
});
