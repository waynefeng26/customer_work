<template>
  <el-card class="bom-mapping-editor">
    <template #header>
      📋 确认列映射
      <el-tag size="small" :type="confidenceType" style="margin-left: 8px">
        {{ formData?.mappingSource }} (置信度 {{ formattedConfidence }})
      </el-tag>
    </template>
    <el-table :data="mappingRows" border stripe>
      <el-table-column prop="originalColumn" label="原始列名" width="200" />
      <el-table-column label="→ 标准字段" width="250">
        <template #default="{ row }">
          <el-select v-model="row.standardField" placeholder="请选择" clearable filterable>
            <el-option
              v-for="field in standardFields"
              :key="field.value"
              :label="field.label"
              :value="field.value"
            />
          </el-select>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="unmappedColumns.length > 0" style="margin-top: 8px; color: var(--el-color-warning)">
      ⚠️ 未映射的列: {{ unmappedColumns.join(', ') }}
    </div>
    <div style="margin-top: 16px; text-align: right">
      <el-checkbox v-model="saveProfile" style="margin-right: 16px">
        保存为客户模板（下次自动确认）
      </el-checkbox>
      <el-button @click="$emit('cancel')">取消</el-button>
      <el-button type="primary" @click="confirmMapping">确认映射</el-button>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'

const props = defineProps<{ formData: Record<string, any> }>()
const emit = defineEmits<{
  confirm: [data: Record<string, any>]
  cancel: []
}>()

const saveProfile = ref(false)

const standardFields = computed(() =>
  (props.formData?.standardFields || []).map((f: any) => ({
    label: f.label || f.value || f,
    value: f.value || f,
  })),
)

const mappingRows = reactive(
  Object.entries(props.formData?.suggestedMapping || {}).map(([orig, std]) => ({
    originalColumn: orig,
    standardField: std as string,
  })),
)

const confidenceType = computed(() => {
  const c = props.formData?.confidence || 0
  return c >= 0.9 ? 'success' : c >= 0.7 ? 'warning' : 'danger'
})

const formattedConfidence = computed(() => {
  const c = props.formData?.confidence || 0
  return `${(c * 100).toFixed(0)}%`
})

const unmappedColumns = computed(() =>
  mappingRows.filter((r) => !r.standardField).map((r) => r.originalColumn),
)

function confirmMapping() {
  const mapping: Record<string, string> = {}
  for (const row of mappingRows) {
    if (row.standardField) {
      mapping[row.originalColumn] = row.standardField
    }
  }
  emit('confirm', {
    mapping,
    saveProfile: saveProfile.value,
    headerRow: props.formData?.headerRow,
    dataStartRow: props.formData?.dataStartRow,
  })
}
</script>

<style scoped>
.bom-mapping-editor {
  max-width: 800px;
}
</style>
