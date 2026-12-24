type VideoLink = {
  source: 'youtube'
  id: string
  isLive: boolean
  url: string
}

const youtubeHosts = new Set(['youtube.com', 'www.youtube.com', 'm.youtube.com', 'music.youtube.com'])

export const youtubeUrl = (id: string, isLive: boolean) =>
  'https://www.youtube.com/' + (isLive ? 'live/' : 'watch?v=') + id

// Never fetch user input verbatim. Return a canonical URL assembled from validated IDs.
export function parseLink(raw: string): VideoLink | null {
  const value = raw.trim()
  if (!/^https:\/\//i.test(value) || value.length > 4096 || /[\s\\]/u.test(value)) return null
  let url: URL
  try { url = new URL(value) } catch { return null }
  if (url.username || url.password || url.port) return null
  const path = url.pathname.replace(/\/$/, '')
  let id: string | null = null
  if (url.hostname === 'youtu.be') id = path.slice(1)
  if (youtubeHosts.has(url.hostname)) {
    if (path === '/watch' && url.searchParams.getAll('v').length === 1) id = url.searchParams.get('v')
    else id = /^\/(?:shorts|live)\/([^/]+)$/.exec(path)?.[1] ?? null
  }
  if (!id || !/^[a-zA-Z0-9_-]{11}$/.test(id)) return null
  const isLive = path.startsWith('/live/')
  return { source: 'youtube', id, isLive, url: youtubeUrl(id, isLive) }
}

// The share sheet may send a URL in "text" with a human-readable caption.
export function readShare(params: URLSearchParams) {
  const links = new Map<string, VideoLink>()
  const fields: string[] = []
  let invalid = false
  for (const field of ['url', 'text', 'title']) {
    for (const value of params.getAll(field)) {
      if (!value) continue
      fields.push(field)
      for (const match of value.matchAll(/https?:\/\/[^\s<>"«»]+/giu)) {
        const link = parseLink(match[0].replace(/[.,;:!?)\]]+$/, ''))
        if (!link) invalid = true
        else if (!links.get(link.id)?.isLive) links.set(link.id, link)
      }
    }
  }
  return { fields, link: !invalid && links.size === 1 ? [...links.values()][0] : null }
}
