export class ApiError extends Error {
  status: number
  constructor(status: number, code: string) {
    super(code)
    this.status = status
  }
}

export async function api<T>(path: string, body?: object, removeKey?: string): Promise<T> {
  const response = await fetch('/api/v2' + path, {
    method: removeKey ? 'DELETE' : body ? 'POST' : 'GET',
    headers: removeKey ? { 'Idempotency-Key': removeKey } : body ? { 'Content-Type': 'application/json' } : {},
    body: body && JSON.stringify(body),
    credentials: 'same-origin',
    signal: AbortSignal.timeout(10000),
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new ApiError(response.status, problem?.error ?? 'unavailable')
  }
  return response.status === 204 ? undefined as T : response.json()
}

const errors: Record<string, string> = {
  rate_limited: 'Слишком много запросов. Подождите немного и повторите.',
  invalid_profile: 'Укажите имя и выберите эмодзи.',
  invalid_link: 'Нужна одна ссылка на видео YouTube или YouTube Music.',
  stale_revision: 'Очередь уже изменилась. Выберите клип ещё раз.',
  live_not_seekable: 'В прямом эфире перемотка недоступна.',
  stale_item: 'На телевизоре уже другой клип.',
  not_waiting: 'Этого клипа больше нет в очереди.',
  tv_offline: 'Телевизор не в сети.',
  captions_unavailable: 'Субтитры недоступны для этого видео.',
  display_unavailable: 'Управление экраном ТВ пока недоступно.',
  party_closed: 'Очередь изменилась. Обнови страницу.',
  unauthorized: 'Войдите заново.',
  owner_required: 'Нужны права владельца.',
  device_missing: 'Это устройство уже отвязано.',
  use_logout: 'Чтобы отвязать свой телефон, выйди из профиля.',
  not_author: 'Можно убрать только свой заказ.',
}
export function describe(error: unknown) {
  return error instanceof ApiError && errors[error.message] || 'Нет ответа от сервера. Проверьте Wi-Fi и повторите.'
}
