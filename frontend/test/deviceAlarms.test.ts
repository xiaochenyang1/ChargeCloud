import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import DeviceAlarmsPage from "../admin/src/DeviceAlarmsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/device-alarms";
const alarm = {
  id: "8", deviceId: "4", deviceCode: "DEMO-PILE", deviceName: "直流桩", gunNo: "01",
  kind: "GUN_FAULT", severity: "CRITICAL", source: "DEVICE_REPORT", state: "OPEN",
  openedAt: 1000, recoveredAt: null,
  orderNo: null, sessionId: null, commandId: null, verification: null, verifiedAt: null,
};
const response = (data: unknown) => ({ data: { data } });
const page = (items: unknown[], nextBeforeId: string | null = null) =>
  response({ stationName: "滨江站", items, nextBeforeId });

let view: VueWrapper;
const button = (label: string) => view.findAll("button").find((item) => item.text() === label)!;
beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("filters the station list and follows the selected filter when paging", async () => {
  api.get.mockResolvedValueOnce(page([alarm]))
    .mockResolvedValueOnce(page([alarm], "8"))
    .mockResolvedValueOnce(page([{ ...alarm, id: "7", recoveredAt: 2000 }]));
  view = mount(DeviceAlarmsPage, { props: { stationId: "12" } });
  await flushPromises();
  await view.get("select").setValue("GUN_FAULT");
  await flushPromises();
  await button("加载更多告警").trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[2]).toEqual([base, expect.objectContaining({ params: {
    beforeId: "8", kind: "GUN_FAULT", state: undefined,
  } })]);
  expect(view.findAll("article")).toHaveLength(2);
  expect(view.text()).toContain("已恢复");
});

it("requires a handling note and displays the server's history without claiming device recovery", async () => {
  const closed = { ...alarm, state: "CLOSED" };
  api.get.mockResolvedValueOnce(page([alarm]))
    .mockResolvedValueOnce(response({ alarm, records: [] }))
    .mockResolvedValueOnce(page([closed]));
  api.post.mockResolvedValue(response({ alarm: closed, records: [
    { action: "CLOSE", actor: "值班员", note: "已登记", recordedAt: 1500 },
  ] }));
  view = mount(DeviceAlarmsPage, { props: { stationId: "12" } });
  await flushPromises();
  await button("查看记录").trigger("click");
  await flushPromises();
  expect(button("关闭告警").attributes()).toHaveProperty("disabled");
  await view.get("textarea").setValue(" 已登记 ");
  await button("关闭告警").trigger("click");
  await flushPromises();
  expect(api.post.mock.calls[0].slice(0, 2)).toEqual([`${base}/8/actions`, { action: "CLOSE", note: "已登记" }]);
  const detail = view.get('section[aria-label="告警详情"]');
  expect(detail.text()).toContain("已关闭 · 尚未确认恢复");
  expect(detail.text()).toContain("值班员");
  expect(detail.find("textarea").exists()).toBe(false);
});

it("shows the order and command evidence separately from operator closure", async () => {
  const timeout = { ...alarm, kind: "STOP_TIMEOUT", source: "COMMAND_TIMEOUT", severity: "WARNING",
    state: "CLOSED", orderNo: "order-8", sessionId: "session-8", commandId: "stop-8", verification: "PENDING" };
  api.get.mockResolvedValueOnce(page([timeout]))
    .mockResolvedValueOnce(response({ alarm: timeout, records: [] }))
    .mockResolvedValueOnce(response({ alarm: { ...timeout, verification: "ENDED", verifiedAt: 2500 }, records: [] }));
  view = mount(DeviceAlarmsPage, { props: { stationId: "12" } });
  await flushPromises();
  expect(view.get("article").text()).toContain("订单 order-8");
  await button("查看记录").trigger("click");
  await flushPromises();
  const detail = view.get('section[aria-label="告警详情"]');
  expect(detail.text()).toContain("已关闭 · 待核实（不代表充电失败）");
  expect(detail.text()).toContain("会话 session-8 · 指令 stop-8");
  await button("刷新详情").trigger("click");
  await flushPromises();
  expect(detail.text()).toContain("已关闭 · 已核实会话结束");
  expect(detail.text()).not.toContain("已恢复");
});

it("opens a linked alarm directly and switches its action from create to view when a ticket exists", async () => {
  api.get.mockResolvedValueOnce(page([alarm]))
    .mockResolvedValueOnce(response({ alarm, records: [], faultTicketId: null }))
    .mockResolvedValueOnce(response({ alarm, records: [], faultTicketId: "21" }));
  view = mount(DeviceAlarmsPage, { props: { stationId: "12", alarmId: "8" } });
  await flushPromises();
  expect(view.get('a[href="#/stations/12/fault-tickets?alarmId=8"]').text()).toContain("创建工单");
  await button("刷新详情").trigger("click");
  await flushPromises();
  expect(view.get('a[href="#/stations/12/fault-tickets?ticketId=21"]').text()).toContain("关联工单 #21");
});
