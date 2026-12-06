<script setup lang="ts">
/**
 * 任务管理（AD-04）
 * 管理员可查看全部任务、下架违规或异常任务（下架后冻结屋币全额退回委托方）。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'

import { adminApi } from '@/api'
import type { Task } from '@/api/types'
import StatusTag from '@/components/StatusTag.vue'
import { formatCoin, formatDateTime } from '@/utils/format'
import { TASK_STATUS_META, TASK_TYPE_META } from '@/utils/constants'

const router = useRouter()

const list = ref<Task[]>([])
const loading = ref(false)
const keyword = ref('')
const statusFilter = ref('')
const page = ref(1)
const size = ref(10)
const total = ref(0)

const statusOptions = Object.entries(TASK_STATUS_META).map(([value, meta]) => ({
  value,
  label: meta.label,
}))

/** 表格里的 row 是 any，直接用它索引 Record<TaskType, …> 会触发隐式 any，这里收口成字符串参数 */
function typeLabel(type: string) {
  return TASK_TYPE_META[type as keyof typeof TASK_TYPE_META]?.label ?? type ?? '—'
}

async function load() {
  loading.value = true
  try {
    const res = await adminApi.fetchAdminTasks({
      keyword: keyword.value || undefined,
      status: statusFilter.value || undefined,
      page: page.value,
      size: size.value,
    })
    list.value = res.list
    total.value = res.total
  } finally {
    loading.value = false
  }
}

/** 条件变化时从第一页重新查 */
function search() {
  page.value = 1
  load()
}

function changePage(p: number) {
  page.value = p
  load()
}

function changeSize(s: number) {
  size.value = s
  page.value = 1
  load()
}

async function handleOffline(row: Task) {
  try {
    const { value } = await ElMessageBox.prompt(
      `下架「${row.title}」会将冻结的 ${row.reward} WB 全额退回委托方，请填写原因`,
      '下架任务',
      {
        inputType: 'textarea',
        inputValidator: (v) => (v && v.trim().length >= 2 ? true : '请填写下架原因'),
      },
    )
    await adminApi.offlineTask(row.id, value)
    ElMessage.success('已下架，屋币已退回')
    await load()
  } catch {
    /* 用户取消 */
  }
}

onMounted(load)
</script>

<template>
  <el-card shadow="never" class="card page-card">
    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索任务标题"
        clearable
        class="w-240"
        @keyup.enter="search"
      />
      <el-select v-model="statusFilter" placeholder="全部状态" clearable class="w-140" @change="search">
        <el-option v-for="o in statusOptions" :key="o.value" :label="o.label" :value="o.value" />
      </el-select>
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text :icon="'Refresh'" @click="load">刷新</el-button>
      <span class="total">共 {{ total }} 条</span>
    </div>

    <div class="table-wrap">
    <el-table v-loading="loading" :data="list" stripe height="100%">
      <el-table-column label="任务" min-width="240">
        <template #default="{ row }">
          <div class="title-cell" @click="router.push(`/tasks/${row.id}`)">
            {{ row.title }}
          </div>
          <div class="sub">{{ typeLabel(row.type) }} · {{ row.location || '地点待定' }}</div>
        </template>
      </el-table-column>

      <el-table-column label="委托方" width="120">
        <template #default="{ row }">{{ row.publisher?.nickname ?? '—' }}</template>
      </el-table-column>

      <el-table-column label="接单方" width="120">
        <template #default="{ row }">
          {{ row.taker?.nickname ?? '—' }}
        </template>
      </el-table-column>

      <el-table-column label="报酬" width="100" align="right">
        <template #default="{ row }">
          <span class="reward">{{ formatCoin(row.reward) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <StatusTag :value="row.status" kind="task" size="small" />
        </template>
      </el-table-column>

      <el-table-column label="发布 / 截止" width="180">
        <template #default="{ row }">
          <div class="sub">{{ formatDateTime(row.createdAt) }}</div>
          <div class="sub">{{ formatDateTime(row.deadline) }}</div>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="router.push(`/tasks/${row.id}`)">
            查看
          </el-button>
          <el-button
            v-if="!['SETTLED', 'CANCELLED', 'EXPIRED'].includes(row.status)"
            size="small"
            link
            type="danger"
            @click="handleOffline(row)"
          >
            下架
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    </div>

    <div class="pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        background
        layout="total, sizes, prev, pager, next, jumper"
        :page-sizes="[10, 20, 50, 100]"
        :total="total"
        @current-change="changePage"
        @size-change="changeSize"
      />
    </div>
  </el-card>
</template>

<style scoped>
.card {
  border-radius: 10px;
}

/* 整屏分页式：卡片撑满主区域，表格占满剩余高度，分页固定在底部 */
.page-card {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 100px);
}

.page-card :deep(.el-card__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.table-wrap {
  flex: 1;
  min-height: 0;
}

.pager {
  display: flex;
  flex-shrink: 0;
  justify-content: flex-end;
  padding-top: 12px;
}

.total {
  margin-left: auto;
  font-size: 13px;
  color: #909399;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
}

.w-240 {
  width: 240px;
}

.w-140 {
  width: 140px;
}

.title-cell {
  font-size: 14px;
  color: #303133;
  cursor: pointer;
}

.title-cell:hover {
  color: var(--wsw-primary);
}

.sub {
  margin-top: 2px;
  font-size: 12px;
  color: #909399;
}

.reward {
  font-weight: 600;
  color: #e6a23c;
}
</style>
