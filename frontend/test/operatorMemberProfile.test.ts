import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorMemberProfilePage from "../admin/src/OperatorMemberProfilePage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({ ...(await original<typeof import("../shared/api")>()), api }));

const base = "/admin/operators/12/members/9";
const order = { id: "9007199254740995", orderNo: "测试订单一", stationName: "授权站点", createdAt: 1769980000000,
  state: "COMPLETED", paymentState: "PAID", paidAmount: "5.46" };
const profile = { tenantId: "12", operatorName: "测试运营商", member: { ownerId: "9", maskedPhone: "139****6543", balance: "9007199254740993" },
  levelName: "银卡", spending: { chargingPaid: "5.46", chargingCount: 1, membershipPaid: "19.90", membershipCount: 1, refundCount: 2,
    summary: { paid: "25.36", refunded: "5.46", discounted: "1.00", netPaid: "19.90" } },
  orders: { items: [order], nextBeforeId: order.id } };
const reply = (value: unknown) => ({ data: { data: value } });
let view: VueWrapper;
const open = () => mount(OperatorMemberProfilePage, { props: { tenantId: "12", ownerId: "9" }, global: { stubs: { RouterLink: true } } });

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("renders scoped spending and follows the exact historical order cursor", async () => {
  api.get.mockResolvedValueOnce(reply(profile)).mockResolvedValueOnce(reply({ ...profile,
    orders: { items: [{ ...order, id: "9007199254740993", orderNo: "测试订单二" }], nextBeforeId: null } }));
  view = open();
  await flushPromises();
  expect(view.text()).toContain("139****6543");
  expect(view.text()).toContain("9007199254740993");
  expect(view.get('[aria-label="本运营商累计消费"]').text()).toContain("¥5.46（2 笔）");
  await view.get("button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { beforeId: order.id } }));
  expect(view.findAll("tbody tr").map(row => row.find("td").text())).toEqual(["测试订单一", "测试订单二"]);
});

it("clears the previously loaded profile when a later page is denied", async () => {
  api.get.mockResolvedValueOnce(reply(profile)).mockRejectedValueOnce({ isAxiosError: true,
    response: { status: 404, data: { message: "记录不存在或未获授权" } } });
  view = open();
  await flushPromises();
  await view.get("button").trigger("click");
  await flushPromises();
  expect(view.get('[role="alert"]').text()).toContain("未获授权");
  expect(view.text()).not.toContain("139****6543");
  expect(view.find("tbody").exists()).toBe(false);
});

it("ignores an old tenant response after navigation changes scope", async () => {
  let finishOld!: (result: unknown) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { finishOld = resolve; })).mockResolvedValueOnce(reply({
    ...profile, tenantId: "13", operatorName: "新运营商", levelName: null, orders: { items: [], nextBeforeId: null },
  }));
  view = open();
  await view.setProps({ tenantId: "13" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  finishOld(reply(profile));
  await flushPromises();
  expect(view.text()).toContain("新运营商");
  expect(view.text()).toContain("暂无本运营商充电记录");
  expect(view.text()).not.toContain("测试运营商");
});
