import { useEffect, useState } from 'react'
import { partyApi } from '../../data/requests.ts'
import { Cover } from '../../ui/components.tsx'
import { videoUrl } from '../../domain/video.ts'
import type { VideoPreview } from '../../domain/protocol.ts'

export function ClipPreview({ id, signedIn, large = false }: { id: string; signedIn: boolean; large?: boolean }) {
  const [info, setInfo] = useState<VideoPreview | null>()
  useEffect(() => {
    if (!signedIn) return
    let active = true
    partyApi.preview(id).then(value => {
      if (active) setInfo(value)
    }).catch(() => { if (active) setInfo(null) })
    return () => { active = false }
  }, [id, signedIn])

  return <div className={'preview' + (large ? ' large' : '')}>
    <Cover id={id} eager />
    <div className="caption">
      <a target="_blank" rel="noreferrer" href={videoUrl(id)}>{info?.title || 'Клип на YouTube'}</a>
      {signedIn && info === undefined ? <p className="skeleton" /> : <p>{info?.channel || 'youtu.be/' + id}</p>}
    </div>
  </div>
}
