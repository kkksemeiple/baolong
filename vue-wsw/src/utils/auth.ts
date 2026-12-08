/**
 * 登录凭证的标签页级存储
 *
 * 使用 sessionStorage 而不是 localStorage：localStorage 在同一浏览器的所有
 * 标签页之间共享，登录第二个账号会覆盖第一个账号的 token。sessionStorage
 * 按标签页隔离，刷新仍保留，关闭标签页后自动清除。
 */

const TOKEN_KEY = 'wsw_token'
const USER_KEY = 'wsw_user'

/** 读取凭证 */
export function getToken(): string {
  return sessionStorage.getItem(TOKEN_KEY) ?? ''
}

/** 保存凭证 */
export function setToken(token: string): void {
  sessionStorage.setItem(TOKEN_KEY, token)
}

/** 清除凭证（退出登录、凭证失效时调用） */
export function clearToken(): void {
  sessionStorage.removeItem(TOKEN_KEY)
  sessionStorage.removeItem(USER_KEY)
}

/** 缓存用户信息，刷新页面时可先渲染再静默更新 */
export function setCachedUser(user: unknown): void {
  sessionStorage.setItem(USER_KEY, JSON.stringify(user))
}

/** 读取缓存的用户信息 */
export function getCachedUser<T>(): T | null {
  const raw = sessionStorage.getItem(USER_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as T
  } catch {
    return null
  }
}
