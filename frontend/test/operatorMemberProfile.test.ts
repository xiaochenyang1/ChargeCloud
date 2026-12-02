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

it("loads coupons and points independently and preserves both large ids and balances", async () => {
  const coupon = { id: "9007199254740997", couponNo: "测试券号", name: "测试折扣券", stationName: "授权站点",
    sourceKind: "CAMPAIGN", state: "AVAILABLE", couponType: "DISCOUNT", payPercent: 85, minimumAmount: 2,
    expiresAt: order.createdAt, usedOrder: null };
  api.get.mockResolvedValueOnce(reply(profile))
    .mockResolvedValueOnce(reply({ items: [coupon], nextBeforeId: coupon.id }))
    .mockResolvedValueOnce(reply({ accounts: [{ balance: "9007199254740993" }], nextBeforeId: null,
      items: [{ id: "1", kind: "REFUND", delta: "-3", recordedAt: order.createdAt, orderNo: order.orderNo }] }))
    .mockResolvedValueOnce(reply({ items: [{ ...coupon, id: "2", name: "过期券", state: "EXPIRED" }], nextBeforeId: null }));
  view = open();
  await flushPromises();
  expect(api.get).toHaveBeenCalledTimes(1);
  const coupons = view.get('[aria-label="本运营商优惠券"]');
  const points = view.get('[aria-label="本运营商积分"]');
  await coupons.get("button").trigger("click");
  await flushPromises();
  expect(coupons.text()).toContain("8.5 折 · 满 2.00 元可用");
  expect(coupons.text()).toContain("活动领取");
  await points.get("button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(`${base}/points`, expect.objectContaining({ params: { beforeId: undefined } }));
  expect(points.text()).toContain("积分余额：9007199254740993");
  expect(points.text()).toContain("退款冲回-3");
  await coupons.get("button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(`${base}/coupons`, expect.objectContaining({ params: { beforeId: coupon.id } }));
  expect(coupons.findAll("tbody tr")).toHaveLength(2);
  expect(coupons.text()).toContain("已过期");
  expect(coupons.find("button").exists()).toBe(false);
});

it("clears all member sections and aborts a concurrent benefit request when access is denied", async () => {
  let finishCoupons!: (result: unknown) => void;
  api.get.mockResolvedValueOnce(reply(profile))
    .mockReturnValueOnce(new Promise(resolve => { finishCoupons = resolve; }))
    .mockRejectedValueOnce({ isAxiosError: true, response: { status: 404, data: { message: "未获授权" } } });
  view = open();
  await flushPromises();
  await view.get('[aria-label="本运营商优惠券"] button').trigger("click");
  await view.get('[aria-label="本运营商积分"] button').trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1][1].signal.aborted).toBe(true);
  finishCoupons(reply({ items: [{ id: "1", name: "旧券" }], nextBeforeId: null }));
  await flushPromises();
  expect(view.get('[role="alert"]').text()).toContain("未获授权");
  expect(view.text()).not.toContain("旧券");
  expect(view.text()).not.toContain("139****6543");
});

it("loads the timeline on demand and sends the exact cursor for the next page", async () => {
  const cursor = "1769980000000:REFUND:9007199254740997";
  const refund = { id: "REFUND:9007199254740997", kind: "REFUND", occurredAt: order.createdAt,
    subject: "退款站点", referenceNo: order.orderNo, amount: "5.46" };
  api.get.mockResolvedValueOnce(reply(profile))
    .mockResolvedValueOnce(reply({ items: [refund], nextCursor: cursor }))
    .mockResolvedValueOnce(reply({ items: [{ ...refund, id: "ORDER_CREATED:12", kind: "ORDER_CREATED", amount: null }], nextCursor: null }));
  view = open();
  await flushPromises();
  expect(api.get).toHaveBeenCalledTimes(1);
  const section = view.get('[aria-label="本运营商业务动态"]');
  await section.get("button").trigger("click");
  await flushPromises();
  expect(section.text()).toContain("退款入账 · 退款站点");
  expect(section.text()).toContain("¥5.46");
  await section.get("button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(`${base}/activity`, expect.objectContaining({ params: { cursor } }));
  expect(section.findAll("li").map(item => item.get("strong").text())).toEqual(["退款入账", "充电下单"]);
  expect(section.find("button").exists()).toBe(false);
});

it("ignores stale activity errors after switching to another owner", async () => {
  let rejectOld!: (reason: unknown) => void;
  api.get.mockResolvedValueOnce(reply(profile))
    .mockReturnValueOnce(new Promise((_, reject) => { rejectOld = reject; }))
    .mockResolvedValueOnce(reply({ ...profile, member: { ...profile.member, ownerId: "10", maskedPhone: "138****2000" } }));
  view = open();
  await flushPromises();
  await view.get('[aria-label="本运营商业务动态"] button').trigger("click");
  await view.setProps({ ownerId: "10" });
  await flushPromises();
  expect(api.get.mock.calls[1][1].signal.aborted).toBe(true);
  rejectOld({ isAxiosError: true, response: { status: 404, data: { message: "旧车主已失去授权" } } });
  await flushPromises();
  expect(view.text()).toContain("138****2000");
  expect(view.text()).not.toContain("旧车主已失去授权");
});
