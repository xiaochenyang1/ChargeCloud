import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import DeviceRuntimeHistoryPage from "../admin/src/DeviceRuntimeHistoryPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const path = "/admin/stations/12/devices/23/runtime-history";
const sample = { eventId: "1", kind: "METER_SAMPLE", occurredAt: "2026-12-02T09:00:00+08:00", gunNo: "A1",
  orderNo: "order-1", sessionId: "session-1", alarmKind: null,
  verification: null, meter: { meterKwh: 12.5, powerKw: 3.6, voltageV: 240, currentA: 15 } };
const resolved = { ...sample, eventId: "1", kind: "ALARM_RESOLVED", alarmKind: "STOP_TIMEOUT",
  verification: "ENDED", meter: null };
const response = (items: Array<typeof sample | typeof resolved> = [sample], nextBefore: string | null = null, deviceCode = "PILE-23") =>
  ({ data: { data: { items, nextBefore, deviceCode, stationName: "测试站" } } });
let view: VueWrapper;

async function mountPage() {
  api.get.mockResolvedValueOnce(response());
  view = mount(DeviceRuntimeHistoryPage, {
    props: { stationId: "12", deviceId: "23" }, global: { stubs: { RouterLink: true } },
  });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("labels cumulative metering and separates alarm verification from physical recovery", async () => {
  await mountPage();
  expect(view.get("ol").text()).toContain("累计表读数 12.5 kWh");
  expect(view.get("details").text()).toContain("session-1");
  api.get.mockResolvedValueOnce(response([resolved]));
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(view.get("ol").text()).toContain("告警核实");
  expect(view.get("ol").text()).toContain("已核实会话结束");
  expect(view.get("ol").text()).not.toContain("告警恢复");
});

it("reuses the applied filters and cursor while loading earlier events", async () => {
  await mountPage();
  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2026-12-01");
  await dates[1].setValue("2026-12-02");
  await view.get("select").setValue("METER");
  const gun = view.get('input[maxlength="32"]');
  await gun.setValue(" a1 ");
  api.get.mockResolvedValueOnce(response([sample], "next"));
  await view.get("form").trigger("submit");
  await flushPromises();
  const filters = { from: "2026-12-01", to: "2026-12-02", group: "METER", gunNo: "A1" };
  expect(api.get).toHaveBeenLastCalledWith(path, expect.objectContaining({ params: { ...filters, before: undefined } }));
  await gun.setValue("02");
  api.get.mockResolvedValueOnce(response([{ ...sample, eventId: "2" }]));
  await view.findAll("button").find(button => button.text() === "加载更早事件")!.trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(path, expect.objectContaining({ params: { ...filters, before: "next" } }));
  expect(view.findAll("ol li")).toHaveLength(2);
});

it("validates dates and drops a stale response when the device changes", async () => {
  await mountPage();
  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2026-11-01");
  await dates[1].setValue("2026-12-02");
  await view.get("form").trigger("submit");
  expect(api.get).toHaveBeenCalledTimes(1);
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  await dates[0].setValue("2026-12-01");
  let finish!: (value: ReturnType<typeof response>) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
  await view.get("form").trigger("submit");
  const signal = api.get.mock.calls[1][1].signal;
  api.get.mockResolvedValueOnce(response([], null, "PILE-45"));
  await view.setProps({ deviceId: "45" });
  finish(response());
  await flushPromises();
  expect(signal.aborted).toBe(true);
  expect(api.get).toHaveBeenLastCalledWith("/admin/stations/12/devices/45/runtime-history", expect.anything());
  expect(view.get("h1").text()).toContain("PILE-45");
  expect(view.text()).toContain("没有符合条件的已留存事件");
  expect(view.find("ol").exists()).toBe(false);
});
