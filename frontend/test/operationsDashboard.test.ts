import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperationsDashboardPage from "../admin/src/OperationsDashboardPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({ ...(await original<typeof import("../shared/api")>()), api }));

const figures = { createdOrders: 2, energyKwh: "0.125", paidAmount: "1.00", refundedAmount: "5.25", netAmount: "-4.25", alarms: 3 };
const report = { from: "2024-02-28", to: "2024-02-29", stationCount: 1, total: figures,
  equipment: { devices: 1, online: 0, offline: 1, maintenance: 1 },
  days: [{ ...figures, day: "2024-02-28" }],
  ranking: [{ ...figures, rank: 1, stationId: "12", stationName: "滨江站" }] };
const response = (data: unknown) => ({ data: { data } });
const link = { props: ["to"], template: '<a :data-target="JSON.stringify(to)"><slot /></a>' };
let view: VueWrapper;

beforeEach(() => { vi.resetAllMocks(); });
afterEach(() => { view?.unmount(); });

async function open(initial: unknown) {
  api.get.mockResolvedValueOnce(response(initial));
  view = mount(OperationsDashboardPage, { global: { stubs: { RouterLink: link } } });
  await flushPromises();
}

it("shows history and live devices separately and keeps drilldown on the returned dates", async () => {
  await open(report);
  expect(view.get('[aria-label="区间总览"]').text()).toContain("-4.25");
  expect(view.get('[aria-label="当前设备概况"]').text()).toContain("不受日期筛选影响");
  expect(view.get(".track .negative").attributes("style")).toContain("left: 0%");
  await view.get("select").setValue("alarms");
  expect(view.get('[aria-label="每日趋势"] li strong').text()).toBe("3");
  await view.findAll('input[type="date"]')[0].setValue("2024-01-01");
  const stationOrders = view.findAll("a").find(anchor => anchor.text() === "本站订单")!;
  expect(JSON.parse(stationOrders.attributes("data-target"))).toEqual({
    path: "/orders", query: { from: report.from, to: report.to, stationId: "12" },
  });
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(api.get).toHaveBeenCalledTimes(1);
});

it("loads the today preset and renders an explicit empty grant state", async () => {
  await open({ ...report, stationCount: 0, ranking: [] });
  expect(view.text()).toContain("当前账号没有获授权的站点");
  expect(view.find('[aria-label="站点净收款排行"]').exists()).toBe(false);
  api.get.mockResolvedValueOnce(response(report));
  await view.findAll("button").find(button => button.text() === "今天")!.trigger("click");
  await flushPromises();
  const [address, config] = api.get.mock.calls[1];
  expect(address).toBe("/admin/operations-dashboard");
  expect(config.params.from).toBe(config.params.to);
  expect(view.text()).toContain("滨江站");
});
