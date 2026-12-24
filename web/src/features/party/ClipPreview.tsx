import { usePreview } from '../../application/queries.tsx'
import { Cover } from '../../ui/components.tsx'
import { videoUrl } from '../../domain/video.ts'

export function ClipPreview({ id, signedIn, large = false }: { id: string; signedIn: boolean; large?: boolean }) {
  const info = usePreview(id, signedIn)
  return <div className={'preview' + (large ? ' large' : '')}>
    <Cover id={id} eager />
    <div className="caption">
      <a target="_blank" rel="noreferrer" href={videoUrl(id)}>{info?.title || 'Клип на YouTube'}</a>
      {signedIn && info === undefined ? <p className="skeleton" /> : <p>{info?.channel || 'youtu.be/' + id}</p>}
    </div>
  </div>
}
