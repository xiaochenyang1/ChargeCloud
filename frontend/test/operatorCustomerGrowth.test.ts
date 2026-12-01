import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorCustomerGrowthPage from "../admin/src/OperatorCustomerGrowthPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/customer-growth";
const period = { from: "2024-02-29", to: "2024-03-01" };
const empty = { payingOwners: 0, firstTimeOwners: 0, returningOwners: 0, newlyRegisteredFirstTimeOwners: 0 };
const total = { payingOwners: 4, firstTimeOwners: 3, returningOwners: 1, newlyRegisteredFirstTimeOwners: 2 };
const report = { tenantId: "12", operatorName: "滨江运营商", ...period, total,
  days: [{ day: period.from, ...total }, { day: period.to, ...empty }],
};

let view: VueWrapper;
async function openReport() {
  api.get.mockResolvedValueOnce({ data: { data: report } });
  view = mount(OperatorCustomerGrowthPage, { props: { tenantId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it("shows the deduplicated cohort and switches the daily growth chart", async () => {
  await openReport();
  expect(view.get("h1").text()).toContain("滨江运营商");
  expect(view.get("dl").text()).toContain("实付车主4");
  expect(view.get("dl").text()).toContain("期内注册且首消费2");
  expect(view.text()).toContain("不是平台总注册量");
  await view.get("select").setValue("returningOwners");
  const points = view.findAll('ul[aria-label="每日回访实付车主"] li');
  expect(points[0].get(":scope > span:last-child").text()).toBe("1");
  expect(points[1].get(":scope > span:last-child").text()).toBe("0");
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
  expect(api.get.mock.calls[1]).toEqual(["/admin/operators/34/customer-growth", expect.objectContaining({ params: period })]);
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.text()).not.toContain("滨江运营商");
  expect(view.text()).toContain("该区间没有实付车主");
});

it("exports the displayed period and not an unsubmitted edit", async () => {
  await openReport();
  const file = new Blob(["workbook"]);
  api.get.mockResolvedValueOnce({ data: file });
  const createObjectURL = vi.fn().mockReturnValue("blob:customer-growth"), revokeObjectURL = vi.fn();
  const linkClick = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.stubGlobal("URL", Object.assign(class extends URL {}, { createObjectURL, revokeObjectURL }));
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  await view.findAll('input[type="date"]')[0].setValue("2024-02-28");
  await view.findAll("button").find(button => button.text().includes("导出当前报表"))!.trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1]).toEqual([`${base}/export`, expect.objectContaining({ params: period, responseType: "blob" })]);
  expect(createObjectURL).toHaveBeenCalledWith(file);
  expect(linkClick.mock.instances[0].download).toBe("运营商用户增长-12-2024-02-29-2024-03-01.xlsx");
  await vi.advanceTimersByTimeAsync(1000);
  expect(revokeObjectURL).toHaveBeenCalledWith("blob:customer-growth");
});
