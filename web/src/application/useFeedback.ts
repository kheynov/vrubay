import { useEffect, useState } from 'react'
import type { Ack } from '../domain/protocol.ts'

export function useFeedback() {
  const [notice, setNotice] = useState('')
  const [undo, setUndo] = useState<Ack>()

  useEffect(() => {
    if (!notice) return
    const id = setTimeout(() => setNotice(''), 5500)
    return () => clearTimeout(id)
  }, [notice])

  useEffect(() => {
    if (!undo) return
    const id = setTimeout(() => setUndo(undefined), 7000)
    return () => clearTimeout(id)
  }, [undo])

  return { notice, setNotice, undo, setUndo }
}
