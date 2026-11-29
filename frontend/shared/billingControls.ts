import { inject, type Component, type InjectionKey } from "vue";

// Shared billing views use the controls supplied by the host application.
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
