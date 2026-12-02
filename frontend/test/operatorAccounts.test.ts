import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorAccountsPage from "../admin/src/OperatorAccountsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/admin-accounts";
const manager = { id: "4", username: "station_manager", role: "STATION_MANAGER", enabled: true, manageable: true };
const operator = { id: "2", username: "operator_admin", role: "OPERATOR_ADMIN", enabled: true, manageable: false };
const response = (items = [manager, operator], operatorName = "本运营商", nextBeforeId: string | null = null) =>
  ({ data: { data: { items, operatorName, nextBeforeId } } });
let view: VueWrapper;

async function mountPage(data = response()) {
  api.get.mockResolvedValueOnce(data);
  view = mount(OperatorAccountsPage, { props: { tenantId: "12" } });
  await flushPromises();
}

function button(text: string) { return view.findAll("button").find(item => item.text() === text)!; }

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("renders privileged accounts read-only and confirms a status change with a reason", async () => {
  await mountPage();
  expect(view.findAll("tbody tr")[1].text()).toContain("只读");
  expect(view.findAll("tbody tr")[1].find("button").exists()).toBe(false);
  await button("停用").trigger("click");
  expect(view.get("form h2").text()).toContain("station_manager");
  await view.get("form").trigger("submit");
  expect(api.put).not.toHaveBeenCalled();
  await view.get("textarea").setValue("  班次调整  ");
  api.put.mockResolvedValueOnce({});
  api.get.mockResolvedValueOnce(response([{ ...manager, enabled: false }, operator]));
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.put).toHaveBeenCalledWith(`${base}/4/status`, { enabled: false, reason: "班次调整" }, expect.any(Object));
  expect(view.get('[role="status"]').text()).toContain("停用账号成功");
  expect(button("启用")).toBeDefined();
});

it("creates a station manager with a station restricted to the active tenant", async () => {
  await mountPage();
  api.get.mockResolvedValueOnce({ data: { data: { items: [{ id: "21", name: "本站" }], nextAfterId: null } } });
  await button("新增站长").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/admin/stations", expect.objectContaining({ params: expect.objectContaining({ tenantId: "12" }) }));
  await view.get('input[autocomplete="off"]').setValue("new_manager");
  await view.get('input[type="password"]').setValue("Sample-Test-2026");
  await view.get("select").setValue("21");
  await view.get("textarea").setValue("新增值班人员");
  api.post.mockResolvedValueOnce({});
  api.get.mockResolvedValueOnce(response());
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.post).toHaveBeenCalledWith(base,
    { username: "new_manager", password: "Sample-Test-2026", stationId: "21", reason: "新增值班人员" }, expect.any(Object));
  expect(view.find('input[type="password"]').exists()).toBe(false);
});

it("uses cursor pagination and clears the selected account on tenant change", async () => {
  await mountPage(response([manager], "本运营商", "4"));
  api.get.mockResolvedValueOnce(response([operator]));
  await button("加载更多账号").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { beforeId: "4" } }));
  expect(view.findAll("tbody tr")).toHaveLength(2);
  await button("重置密码").trigger("click");
  await view.get('input[type="password"]').setValue("Sample-Test-2026");
  api.get.mockResolvedValueOnce(response([], "另一运营商"));
  await view.setProps({ tenantId: "18" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.find("form").exists()).toBe(false);
  expect(view.text()).not.toContain("station_manager");
});
