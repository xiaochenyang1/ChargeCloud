import { inject, type Component, type InjectionKey } from "vue";

// 共享账单页使用宿主应用的控件。
export const billingControlsKey: InjectionKey<{
  Button: Component;
  Field: Component;
  Form: Component;
  Collapse: Component;
  CollapseItem: Component;
}> = Symbol("billing controls");

export function useBillingControls() {
  const controls = inject(billingControlsKey);
  if (!controls) throw new Error("未配置账单组件");
  return controls;
}
