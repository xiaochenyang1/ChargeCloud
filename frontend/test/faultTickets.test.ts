import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import FaultTicketsPage from "../admin/src/FaultTicketsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/stations/12/fault-tickets";
const ticket = {
  id: "21", alarmId: "8", alarmKind: "GUN_FAULT", deviceCode: "PILE", deviceName: "直流桩", gunNo: "01",
  orderNo: null, assigneeId: null, assignee: null, state: "OPEN", revision: 1, updatedAt: 1000,
};
const candidate = { id: "3", username: "本站站长" };
const created = { action: "CREATE", actor: "值班员", note: "检查枪位", revision: 1, recordedAt: 1000, assignee: null };
const assigned = { ...ticket, assignee: candidate.username, assigneeId: candidate.id, state: "ASSIGNED", revision: 2 };
const response = (data: unknown) => ({ data: { data } });
const page = (items: unknown[], nextBeforeId: string | null = null) => response({ stationName: "滨江站", items, nextBeforeId });
const detail = (current: unknown, availableActions: string[], records: unknown[] = [created]) =>
  response({ ticket: current, records, availableActions, assignees: [candidate] });

let view: VueWrapper;
const button = (label: string) => view.findAll("button").find((item) => item.text() === label)!;
beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("opens a ticket from an alarm and dispatches using the returned revision", async () => {
  api.get.mockResolvedValueOnce(page([])).mockResolvedValueOnce(page([ticket])).mockResolvedValueOnce(page([assigned]));
  api.post.mockResolvedValueOnce(detail(ticket, ["ASSIGN"]))
    .mockResolvedValueOnce(detail(assigned, [], [created, { ...created, action: "ASSIGN", revision: 2, assignee: candidate.username }]));
  view = mount(FaultTicketsPage, { props: { stationId: "12", alarmId: "8" } });
  await flushPromises();
  const form = view.get('form[aria-label="从告警创建工单"]');
  expect(button("创建工单").attributes()).toHaveProperty("disabled");
  await form.get("textarea").setValue(" 检查枪位 ");
  await form.trigger("submit");
  await flushPromises();
  expect(api.post.mock.calls[0].slice(0, 2)).toEqual([base, { alarmId: "8", note: "检查枪位" }]);
  expect(view.get('a[href="#/stations/12/device-alarms?alarmId=8"]').text()).toContain("关联告警 #8");
  const action = view.get('form[aria-label="工单操作"]');
  await action.get("select").setValue("ASSIGN");
  await action.get("textarea").setValue("开始检查");
  expect(button("确认操作").attributes()).toHaveProperty("disabled");
  await action.findAll("select")[1].setValue(candidate.id);
  await action.trigger("submit");
  await flushPromises();
  expect(api.post.mock.calls[1].slice(0, 2)).toEqual([`${base}/21/actions`, {
    action: "ASSIGN", assigneeId: candidate.id, expectedRevision: 1, note: "开始检查",
  }]);
  expect(view.get('section[aria-label="工单详情"]').text()).toContain("分派给 本站站长");
});

it("deep-links to the detail and only exposes actions allowed by the server", async () => {
  const awaiting = { ...assigned, state: "AWAITING_ACCEPTANCE", revision: 3 };
  api.get.mockResolvedValueOnce(page([awaiting])).mockResolvedValueOnce(detail(awaiting, ["ACCEPT", "RETURN"]))
    .mockResolvedValueOnce(page([{ ...awaiting, state: "ACCEPTED" }]));
  api.post.mockResolvedValueOnce(detail({ ...awaiting, state: "ACCEPTED", revision: 4 }, []));
  view = mount(FaultTicketsPage, { props: { stationId: "12", ticketId: "21" } });
  await flushPromises();
  expect(api.get.mock.calls[1][0]).toBe(`${base}/21`);
  const form = view.get('form[aria-label="工单操作"]');
  expect(form.findAll("option").map((item) => item.attributes("value"))).toEqual(["", "ACCEPT", "RETURN"]);
  await form.get("select").setValue("ACCEPT");
  await form.get("textarea").setValue("现场验收完成");
  await form.trigger("submit");
  await flushPromises();
  expect(api.post.mock.calls[0][1]).toEqual({ action: "ACCEPT", expectedRevision: 3, note: "现场验收完成" });
  expect(view.get('section[aria-label="工单详情"]').text()).toContain("已验收");
  expect(view.text()).toContain("不代表告警恢复");
});
