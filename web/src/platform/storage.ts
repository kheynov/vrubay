export function storage(key: string, value?: string) {
  try {
    if (value === '') localStorage.removeItem(key)
    else if (value !== undefined) localStorage.setItem(key, value)
    return localStorage.getItem(key) || ''
  } catch { return '' }
}
