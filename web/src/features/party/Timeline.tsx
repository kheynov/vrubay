import { useEffect, useRef, useState } from 'react'
import { clock } from '../../ui/components.tsx'

type Props = {
  confirmed: number
  duration: number
  disabled: boolean
  seek: (position: number) => void
}

export function Timeline({ confirmed, duration, disabled, seek }: Props) {
  const [preview, setPreview] = useState<number>()
  const moving = useRef(false)
  const position = preview ?? confirmed

  useEffect(() => {
    if (disabled) {
      moving.current = false
      setPreview(undefined)
    }
  }, [disabled])

  function cancelDrag() {
    moving.current = false
    setPreview(undefined)
  }
  function commit(ms: number) {
    cancelDrag()
    seek(ms)
  }

  return <>
      <input type="range" className="scrubber" min={0} max={duration || 1} step={1}
        value={duration ? Math.min(duration, position) : 0}
        disabled={!duration || disabled} aria-label="Перемотка" aria-valuetext={clock(position)}
        style={{ backgroundSize: (duration ? Math.min(100, position * 100 / duration) : 0) + '% 4px' }}
        onPointerDown={e => {
          // Let the native range handle capture; explicit capture blocks dragging in WebKit.
          moving.current = true
          setPreview(e.currentTarget.valueAsNumber)
        }}
        onChange={e => {
          if (moving.current) setPreview(e.currentTarget.valueAsNumber)
          else commit(e.currentTarget.valueAsNumber)
        }}
        onKeyDown={e => {
          if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
            e.preventDefault()
            commit(position + (e.key === 'ArrowLeft' ? -5000 : 5000))
          }
        }}
        onPointerCancel={cancelDrag}
        onPointerUp={e => {
          if (!moving.current) return
          if (!disabled) commit(e.currentTarget.valueAsNumber)
          else cancelDrag()
        }} />
      <div className="timecode"><time>{clock(position)}</time><time>{duration ? clock(duration) : '–:––'}</time></div>
  </>
}
