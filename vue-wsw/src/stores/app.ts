/**
 * 应用级状态
 * 负责：导航栏未读角标、任务分类字典缓存
 */
import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { messageApi, taskApi } from '@/api'
import type { TaskCategory } from '@/api/types'

export const useAppStore = defineStore('app', () => {
  /** 各类型未读数 */
  const unread = ref({ task: 0, fund: 0, forum: 0, system: 0, total: 0 })
  /** 私信未读数（顶部消息红点用） */
  const messageUnread = ref(0)
  /** 用户点击过“消息”后，先隐藏顶部红点；有新消息时再出现 */
  const messageDotDismissed = ref(false)
  /** 任务分类（下拉框用，只需拉一次） */
  const categories = ref<TaskCategory[]>([])
  const categoriesLoaded = ref(false)

  const hasUnread = computed(() => unread.value.total > 0)
  const showMessageDot = computed(
    () => messageUnread.value > 0 && !messageDotDismissed.value,
  )

  /** 刷新私信未读数 */
  async function refreshMessageUnread() {
    try {
      const list = await messageApi.fetchConversations()
      const total = list.reduce((sum, c) => sum + (c.unreadCount ?? 0), 0)
      if (total > messageUnread.value) {
        messageDotDismissed.value = false
      }
      messageUnread.value = total
      if (total === 0) {
        messageDotDismissed.value = false
      }
    } catch {
      // 未登录或网络问题时静默失败
    }
  }

  /** 打开消息列表后清掉顶部红点，但会话里的未读徽标仍由 ChatView 处理 */
  function dismissMessageDot() {
    messageDotDismissed.value = true
  }

  /** 刷新未读数量（登录后调用，之后可配合轮询） */
  async function refreshUnread() {
    try {
      unread.value = await messageApi.fetchUnreadCount()
    } catch {
      // 未登录或网络问题时静默失败，不影响主流程
    }
  }

  /** 加载任务分类 */
  async function loadCategories() {
    if (categoriesLoaded.value) return categories.value
    const list = await taskApi.fetchTaskCategories()
    categories.value = list
    categoriesLoaded.value = true
    return list
  }

  /** 退出登录时清空 */
  function reset() {
    unread.value = { task: 0, fund: 0, forum: 0, system: 0, total: 0 }
    messageUnread.value = 0
    messageDotDismissed.value = false
  }

  return {
    unread,
    messageUnread,
    showMessageDot,
    hasUnread,
    categories,
    refreshUnread,
    refreshMessageUnread,
    dismissMessageDot,
    loadCategories,
    reset,
  }
})
