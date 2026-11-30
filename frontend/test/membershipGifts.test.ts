import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import MembershipPlansPage from "../admin/src/MembershipPlansPage.vue";
import OwnerMembership from "../h5/src/OwnerMembership.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const plan = {
  id: "3",
  name: "月卡",
  operatorName: "甲运营商",
  price: "19.90",
  durationDays: 30,
  giftPoints: 45,
  benefits: "会员权益",
  revision: 4,
  published: true,
};
let view: VueWrapper;
beforeEach(() => {
  sessionStorage.clear();
  vi.resetAllMocks();
});
afterEach(() => view?.unmount());

it("validates a configured gift and sends an explicit zero when switching it off", async () => {
  api.get.mockResolvedValue({
    data: { data: { items: [plan], nextAfterId: null } },
  });
  api.put.mockResolvedValue({
    data: { data: { ...plan, revision: 5, giftPoints: 0 } },
  });
  view = mount(MembershipPlansPage, { props: { tenantId: "1" } });
  await flushPromises();
  expect(view.get("article").text()).toContain("开通或续费赠送 45 分");
  await view
    .findAll("button")
    .find((button) => button.text() === "编辑")!
    .trigger("click");
  const field = view.get('input[inputmode="numeric"]');
  expect((field.element as HTMLInputElement).value).toBe("45");
  await field.setValue("1.5");
  await view.get("form").trigger("submit");
  expect(view.get('[role="alert"]').text()).toContain("整数");
  expect(api.put).not.toHaveBeenCalled();
  await field.setValue("0");
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.put.mock.calls[0][1].giftPoints).toBe(0);
  expect(api.put.mock.calls[0][2].params.expectedRevision).toBe(4);
  expect(view.get("article").text()).toContain("不赠送积分");
});

it.each([
  ["PENDING", "付款确认后赠送 45 分"],
  ["PAID", "本单已赠送 45 分"],
  ["CLOSED", "未发放本单约定的 45 分"],
])(
  "shows the gift snapshot for a %s purchase and retains the operator on return",
  async (state, message) => {
    sessionStorage.setItem(ownerTokenKey, "owner");
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        "/memberships/:no",
        "/points",
        "/membership-plans",
        "/memberships",
        "/account",
      ].map((path) => ({ path, component: { template: "<main/>" } })),
    });
    await router.push("/memberships/M001?from=points&tenantId=3");
    api.get.mockResolvedValue({
      data: {
        data: {
          ...plan,
          planName: plan.name,
          planRevision: 4,
          createdAt: 1,
          purchaseNo: "M001",
          state,
        },
      },
    });
    view = mount(OwnerMembership, {
      props: { purchaseNo: "M001" },
      global: { plugins: [router] },
    });
    await flushPromises();
    expect(view.text()).toContain(message);
    expect(view.get("a").attributes("href")).toContain("/points?tenantId=3");
  },
);
