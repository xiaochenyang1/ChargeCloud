import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorMemberConversionPage from "../admin/src/OperatorMemberConversionPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/member-conversion";
const period = { from: "2024-02-29", to: "2024-03-01" };
const empty = { firstPaidMembers: 0, renewalOrders: 0, eligibleChargingOwners: 0, convertedChargingOwners: 0, conversionPercent: null };
const total = { firstPaidMembers: 2, renewalOrders: 1, eligibleChargingOwners: 3, convertedChargingOwners: 1, conversionPercent: "33.33" };
const report = { tenantId: "12", operatorName: "滨江运营商", ...period, total,
  days: [{ day: period.from, ...total }, { day: period.to, ...empty }],
};

let view: VueWrapper;
async function openReport() {
  api.get.mockResolvedValueOnce({ data: { data: report } });
  view = mount(OperatorMemberConversionPage, { props: { tenantId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows first payments separately from cohort conversion and distinguishes no denominator", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("滨江运营商");
  expect(view.get("dl").text()).toContain("首次付费人数2");
  expect(view.get("dl").text()).toContain("转化率33.33%");
  await view.get("select").setValue("conversionPercent");
  const points = view.findAll('ul[aria-label="每日转化率"] li');
  expect(points[0].text()).toContain("33.33%");
  expect(points[1].text()).toContain("—");
});

it("validates the dates and clears the old tenant data during navigation", async () => {
  await openReport();
  const [from, to] = view.findAll('input[type="date"]');
  await from.setValue(period.from);
  await to.setValue("2024-03-31");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
  await to.setValue(period.to);
  api.get.mockResolvedValueOnce({ data: { data: { ...report, tenantId: "34", operatorName: "另一运营商", total: empty } } });
  await view.setProps({ tenantId: "34" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  expect(api.get.mock.calls[1]).toEqual(["/admin/operators/34/member-conversion", expect.objectContaining({ params: period })]);
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.text()).not.toContain("滨江运营商");
});

it("exports the displayed period and not an unsubmitted edit", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:conversion"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-28");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: period, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("运营商会员转化-12-2024-02-29-2024-03-01.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:conversion");
});
