import type { QueueItem } from './protocol.ts'

export const imageUrl = (id: string) => 'https://i.ytimg.com/vi/' + id + '/mqdefault.jpg'
export const videoUrl = (id: string) => 'https://youtu.be/' + id
export const titleOf = (item: QueueItem) => item.title || 'YouTube · ' + item.videoId
