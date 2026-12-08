<script setup lang="ts">
/**
 * 数据看板（AD-05）
 *
 * 关键恒等式：流通量 + 冻结量 = 累计发行 − 累计回收 + 欠款
 * 欠款是平台应收，不属于流通货币，必须放在等式右侧。
 * 趋势图用纯 CSS 柱状图实现，避免引入图表库依赖。
 */
import { computed, onMounted, ref } from 'vue'

import { adminApi } from '@/api'
import type { AdminOverview, TrendPoint } from '@/api/types'
import { formatNumber } from '@/utils/format'

const overview = ref<AdminOverview | null>(null)
const trend = ref<TrendPoint[]>([])
const loading = ref(false)

/** 恒等式是否成立：由后端统一计算（流通 + 冻结 = 发行 − 回收 + 欠款） */
const balanced = computed(() => overview.value?.balanced ?? true)

/** 趋势图最大值，用于计算柱高百分比 */
const maxValue = computed(() => {
  if (!trend.value.length) return 1
  return Math.max(...trend.value.map((t) => Math.max(t.published, t.claimed))) || 1
})

/** 纵轴取整到 4 的倍数，保证 0/25/50/75/100% 刻度都是整数 */
const yMax = computed(() => Math.max(4, Math.ceil(maxValue.value / 4) * 4))

/** 纵轴刻度：上到下依次为 100%、75%、50%、25%、0 */
const yTicks = computed(() =>
  [1, 0.75, 0.5, 0.25, 0].map((ratio) => ({
    value: Math.round(yMax.value * ratio),
    bottom: ratio * 100,
  })),
)

function barHeight(value: number): string {
  return `${Math.min(100, (value / yMax.value) * 100)}%`
}

/** 横轴只标 6 个日期，避免 30 个标签挤在一起 */
const xTicks = computed(() => {
  const n = trend.value.length
  if (!n) return []
  const picks = n <= 6 ? [...Array(n).keys()] : [0, 5, 10, 15, 20, 25, n - 1]
  return [...new Set(picks)].map((i) => {
    const percent = n === 1 ? 0 : (i / (n - 1)) * 100
    const point = trend.value[i]!
    return {
      key: point.date,
      label: point.date.slice(5),
      style: {
        left: `${percent}%`,
        transform: i === 0 ? 'none' : i === n - 1 ? 'translateX(-100%)' : 'translateX(-50%)',
      },
    }
  })
})

function barTitle(point: TrendPoint): string {
  return `${point.date}　发布 ${point.published} / 接单 ${point.claimed}`
}

async function load() {
  loading.value = true
  try {
    const [o, t] = await Promise.all([adminApi.fetchOverview(), adminApi.fetchTrend(30)])
    overview.value = o
    trend.value = t
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div v-loading="loading">
    <!-- 概览卡片 -->
    <div v-if="overview" class="cards">
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">用户数</div>
        <div class="stat-value">{{ formatNumber(overview.userCount) }}</div>
      </el-card>
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">任务数</div>
        <div class="stat-value">{{ formatNumber(overview.taskCount) }}</div>
      </el-card>
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">帖子数</div>
        <div class="stat-value">{{ formatNumber(overview.postCount) }}</div>
      </el-card>
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">完成率</div>
        <div class="stat-value">{{ overview.finishRate }}%</div>
      </el-card>
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">
          当前纠纷中
          <el-tooltip
            content="当前处于争议处理中（DISPUTED）的任务数 ÷ 全部任务数；历史已裁决纠纷不计入，所以发生过纠纷后这里也可能显示 0%。"
            placement="top"
          >
            <el-icon class="info-icon"><InfoFilled /></el-icon>
          </el-tooltip>
        </div>
        <div class="stat-value" :class="{ danger: overview.disputeRate > 5 }">
          {{ overview.disputeRate }}%
        </div>
      </el-card>
    </div>

    <!-- 资金概览 -->
    <el-card v-if="overview" shadow="never" class="block">
      <template #header>
        <div class="card-head">
          <span class="card-title">屋币资金概览</span>
          <el-tag :type="balanced ? 'success' : 'danger'" size="small">
            {{ balanced ? '对账通过' : '账目异常' }}
          </el-tag>
        </div>
      </template>

      <div class="coin-grid">
        <div class="coin-item">
          <div class="coin-label">累计发行</div>
          <div class="coin-value">{{ formatNumber(overview.coinIssued) }}</div>
        </div>
        <div class="coin-item">
          <div class="coin-label">当前流通</div>
          <div class="coin-value">{{ formatNumber(overview.coinCirculating) }}</div>
        </div>
        <div class="coin-item">
          <div class="coin-label">冻结中</div>
          <div class="coin-value">{{ formatNumber(overview.coinFrozen) }}</div>
        </div>
        <div class="coin-item">
          <div class="coin-label">已回收</div>
          <div class="coin-value">{{ formatNumber(overview.coinRecycled) }}</div>
        </div>
        <div class="coin-item">
          <div class="coin-label">欠款</div>
          <div class="coin-value">{{ formatNumber(overview.coinDebt) }}</div>
        </div>
      </div>

      <el-alert
        :type="balanced ? 'success' : 'error'"
        :closable="false"
        show-icon
        class="mt-16"
      >
        <template #title>
          恒等式校验：流通 {{ overview.coinCirculating }} + 冻结 {{ overview.coinFrozen }} =
          {{ overview.coinCirculating + overview.coinFrozen }}，
          发行 {{ overview.coinIssued }} − 回收 {{ overview.coinRecycled }} +
          欠款 {{ overview.coinDebt }} =
          {{ overview.coinIssued - overview.coinRecycled + overview.coinDebt }}
        </template>
        <template #default>
          发行 = 注册赠送 + 管理员发币 + 正向冲正；回收 = 违约金扣罚 + 负向冲正。
          欠款是平台应收（罚金中尚未扣到的部分），不属于流通货币，所以加在等式右侧；
          旧写法把它加在左侧，会让每笔欠款 D 的两边相差 2D。
        </template>
      </el-alert>
    </el-card>

    <!-- 趋势图 -->
    <el-card shadow="never" class="block">
      <template #header>
        <div class="card-head">
          <span class="card-title">近 30 天趋势</span>
          <div class="legend">
            <span class="legend-item"><i class="dot published" />发布量</span>
            <span class="legend-item"><i class="dot claimed" />接单量</span>
          </div>
        </div>
      </template>

      <div class="chart-wrap">
        <!-- 纵轴刻度 -->
        <div class="y-axis">
          <span v-for="tick in yTicks" :key="tick.bottom" class="y-label">{{ tick.value }}</span>
        </div>

        <!-- 绘图区：网格线 + 柱子 -->
        <div class="plot">
          <div class="grid" aria-hidden="true">
            <i
              v-for="tick in yTicks"
              :key="tick.bottom"
              class="grid-line"
              :style="{ bottom: `${tick.bottom}%` }"
            />
          </div>
          <div class="chart">
            <div
              v-for="point in trend"
              :key="point.date"
              class="bar-group"
              :title="barTitle(point)"
            >
              <div class="bar published" :style="{ height: barHeight(point.published) }" />
              <div class="bar claimed" :style="{ height: barHeight(point.claimed) }" />
            </div>
          </div>
        </div>
      </div>

      <!-- 横轴日期 -->
      <div class="axis">
        <span v-for="tick in xTicks" :key="tick.key" :style="tick.style">{{ tick.label }}</span>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 14px;
}

.stat-card {
  border-radius: 10px;
}

.stat-label {
  font-size: 13px;
  color: #909399;
}

.stat-value {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 700;
  color: #303133;
}

.stat-value.danger {
  color: #f56c6c;
}

.block {
  margin-top: 16px;
  border-radius: 10px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.coin-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 16px;
}

.coin-label {
  font-size: 12px;
  color: #909399;
}

.coin-value {
  margin-top: 6px;
  font-size: 20px;
  font-weight: 600;
  color: var(--wsw-primary);
}

.legend {
  display: flex;
  gap: 16px;
  font-size: 12px;
  color: #909399;
}

.legend-item {
  display: flex;
  align-items: center;
  gap: 4px;
}

.dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 2px;
}

.dot.published {
  background: var(--wsw-primary);
}

.dot.claimed {
  background: #67c23a;
}

.chart-wrap {
  display: flex;
  gap: 8px;
  padding-top: 10px;
}

.y-axis {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  width: 28px;
  height: 180px;
  font-size: 12px;
  color: #909399;
  text-align: right;
  line-height: 1;
}

.plot {
  position: relative;
  flex: 1;
  height: 180px;
}

.grid {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.grid-line {
  position: absolute;
  left: 0;
  right: 0;
  border-top: 1px dashed #ebeef5;
}

.chart {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: flex-end;
  gap: 3px;
}

.bar-group {
  display: flex;
  flex: 1;
  align-items: flex-end;
  gap: 1px;
  height: 100%;
  cursor: default;
}

.bar {
  flex: 1;
  min-height: 0;
  border-radius: 1px 1px 0 0;
  transition: height 0.3s;
}

.bar.published {
  background: var(--wsw-primary);
}

.bar.claimed {
  background: #67c23a;
}

.axis {
  position: relative;
  height: 18px;
  margin-top: 8px;
  margin-left: 36px;
  font-size: 12px;
  color: #909399;
}

.axis span {
  position: absolute;
  top: 0;
  white-space: nowrap;
}

.info-icon {
  margin-left: 2px;
  vertical-align: -2px;
  color: #909399;
  cursor: help;
}

.mt-16 {
  margin-top: 16px;
}
</style>
