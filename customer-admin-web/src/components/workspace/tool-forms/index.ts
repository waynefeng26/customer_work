import { defineAsyncComponent, type Component } from 'vue'

/** TOOL_SUSPENDED 自定义表单组件注册表。formType → 异步加载的 Vue 组件。 */
const formRegistry: Record<string, () => Promise<{ default: Component }>> = {
  bom_job_creation: () => import('./BomJobCreationForm.vue'),
  bom_mapping_confirmation: () => import('./BomMappingEditor.vue'),
}

export function resolveToolForm(formType: string): Component | null {
  const loader = formRegistry[formType]
  if (!loader) return null
  return defineAsyncComponent(loader)
}
