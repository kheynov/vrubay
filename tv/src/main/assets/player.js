// The server owns the queue. Never choose a successor in the iframe.
function createPlayer() {
  let key = '', video = '', generation = 0, player = null
  let state = 'idle', note = '', ready = false, offset = 0, wanted = false
  let live = false, seekId = ''
  let script, events = []

  function position() {
    if (live) return 0
    return ready ? Number(player.getCurrentTime()) || 0 : offset
  }
  function report(type) {
    events.push({ type, positionMs: Math.max(0, Math.round(position() * 1000)) })
  }
  function detach() {
    ++generation
    ready = false
    if (player) player.destroy()
    player = null
    document.getElementById('mount').textContent = ''
  }
  function stop() {
    detach()
    live = false
    seekId = ''
    key = video = note = ''
    state = 'idle'
    offset = 0
    events = []
    wanted = false
  }
  function hold(reason, notify = true) {
    offset = position()
    detach()
    state = 'held'
    note = reason
    if (notify) report('PlayerError')
  }
  function finish(type) {
    report(type)
    detach()
    state = 'finished'
    note = type === 'Failed' ? 'Видео недоступно' : ''
  }
  function start() {
    detach()
    if (!navigator.onLine) return hold('Нет сети')
    const token = generation
    state = 'loading'
    note = ''
    if (!window.YT || !window.YT.Player) {
      if (script) script.remove()
      window.onYouTubeIframeAPIReady = () => {
        if (token === generation) start()
      }
      script = document.createElement('script')
      script.onerror = () => {
        if (token === generation) hold('YouTube недоступен')
      }
      script.src = 'https://www.youtube.com/iframe_api'
      document.head.appendChild(script)
      return
    }

    const target = document.createElement('div')
    document.getElementById('mount').appendChild(target)
    player = new window.YT.Player(target, {
      width: '100%', height: '100%', videoId: video,
      playerVars: { origin: location.origin, playsinline: 1, controls: 1, autoplay: 0 },
      events: {
        onReady(event) {
          if (token !== generation) return
          ready = true
          if (offset > 0) event.target.seekTo(offset, true)
          if (wanted) event.target.playVideo()
        },
        onStateChange(event) {
          if (token !== generation) return
          switch (event.data) {
            case 0: finish('Ended'); break
            case 1:
            case 2:
              wanted = event.data === 1
              state = wanted ? 'playing' : 'paused'
              note = ''
              report(wanted ? 'Started' : 'Paused')
              break
            case 3:
              state = 'buffering'
              break
          }
        },
        onAutoplayBlocked() {
          if (token !== generation) return
          wanted = false
          state = 'blocked'
          note = 'Нажмите воспроизведение в плеере'
          report('AutoplayBlocked')
        },
        onError(event) {
          if (token !== generation) return
          if (navigator.onLine && [2, 100, 101, 150].includes(event.data)) finish('Failed')
          else hold('Ошибка плеера · ' + event.data)
        }
      }
    })
  }
  function load(attempt, id, ms, play, isLive = false) {
    stop()
    key = attempt
    video = id
    live = isLive
    offset = live ? 0 : ms / 1000
    wanted = play
    if (play) start()
    else {
      state = 'paused'
      report('Paused')
    }
  }
  function command(attempt, action, ms, id = '') {
    if (!key || key !== attempt || state === 'finished') return
    if (action === 'PLAY') {
      wanted = true
      if (ready) player.playVideo()
      else if (state !== 'loading') start()
    } else if (action === 'PAUSE') {
      wanted = false
      if (ready && state === 'playing') player.pauseVideo()
      else {
        offset = position()
        detach()
        state = 'paused'
        note = ''
        report('Paused')
      }
    } else if (action === 'SEEK' && !live) {
      seekId = id
      offset = Math.max(0, ms / 1000)
      if (ready) player.seekTo(offset, true)
      else report('Position')
    }
  }
  window.addEventListener('offline', () => {
    if (key && state !== 'finished') hold('Нет сети')
  })
  function snapshot() {
    const duration = ready && !live ? Number(player.getDuration()) || 0 : 0
    return { key, seekId, state, note, online: navigator.onLine, durationMs: Math.round(duration * 1000),
      positionMs: Math.max(0, Math.round(position() * 1000)), events: events.splice(0) }
  }
  return { load, command, stop, snapshot, hold: () => hold('Нет ответа плеера', false) }
}
