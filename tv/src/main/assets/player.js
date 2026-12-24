// The server owns the queue. Never choose a successor in the iframe.
function createPlayer() {
  let key = '', video = '', generation = 0, player = null
  let state = 'idle', note = '', ready = false, offset = 0, wanted = false
  let live = false, seekId = ''
  let script, events = []
  let sample = null
  let captions = null

  // URL shape is only a hint. isLiveContent can also describe an archived stream.
  function detectMode() {
    if (!ready) return
    let data
    try { if (player.getVideoData) data = player.getVideoData() } catch (error) { /* Optional iframe metadata. */ }
    if (data && data.video_id && data.video_id !== video) return
    let detected = data && data.isLive
    if (typeof detected !== 'boolean') {
      // A stream's duration is elapsed airtime. Never classify from zero or a single sample.
      if (state !== 'playing') return
      const duration = Number(player.getDuration())
      const time = Number(player.getCurrentTime())
      if (!Number.isFinite(duration) || duration <= 0 || !Number.isFinite(time) || time < 0) return
      if (!sample || time < sample.time || duration < sample.duration) sample = { duration, time }
      if (time - sample.time < 10) return
      const growth = duration - sample.duration
      sample = { duration, time }
      if (growth > 0 && growth < 3) return
      detected = growth >= 3
    }
    if (live === detected) return
    live = detected
    if (live) { offset = 0; seekId = '' }
    report(live ? 'Live' : 'OnDemand')
  }

  function position() {
    if (live) return 0
    return ready ? Number(player.getCurrentTime()) || 0 : offset
  }
  function report(type) {
    events.push({ type, positionMs: Math.max(0, Math.round(position() * 1000)) })
  }
  function detach() {
    ++generation
    sample = null
    captions = null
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
          captions = captionController(event.target, report)
          detectMode()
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
              detectMode()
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
    if (action === 'CAPTIONS_ON' || action === 'CAPTIONS_OFF') {
      if (captions) captions.request(action === 'CAPTIONS_ON')
    } else if (action === 'PLAY') {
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
    if (captions) captions.poll()
    detectMode()
    const duration = ready && !live ? Number(player.getDuration()) || 0 : 0
    return { key, seekId, state, note, online: navigator.onLine, durationMs: Math.round(duration * 1000),
      positionMs: Math.max(0, Math.round(position() * 1000)), events: events.splice(0) }
  }
  return { load, command, stop, snapshot, hold: () => hold('Нет ответа плеера', false) }
}

// The iframe exposes caption tracks on some versions only. Poll with the existing
// player sample: loading a module or changing tracks is asynchronous.
function captionController(player, report) {
  if (!player.getOption || !player.setOption) return null
  let last, preferred, request, assumed, unavailable = false

  function publish(value) {
    if (last !== value) {
      last = value
      report(value)
    }
  }

  function poll() {
    try {
      // YouTube can retain the previous language in 'track' after unloading
      // captions. Only read it while the module is actually present.
      const modules = player.getOptions && player.getOptions()
      const loaded = !Array.isArray(modules) || modules.includes('captions')
      const track = loaded && player.getOption('captions', 'track')
      const enabled = !!(track && track.languageCode)
      if (enabled) preferred = track
      const tracks = player.getOption('captions', 'tracklist')
      const available = preferred || (tracks && tracks[0])

      if (request) {
        const elapsed = Date.now() - request.start
        if (!request.enabled && enabled && !request.sent && elapsed >= 1000 && player.unloadModule) {
          player.unloadModule('captions')
          request.sent = true
        }
        if (request.enabled && !request.sent && (loaded || elapsed >= 1300)) {
          // A newly loaded module can expose a list before selecting a track.
          if (available) {
            player.setOption('captions', 'track', available)
            request.sent = true
          } else if (elapsed >= 1300 && player.loadModule && player.getOptions) {
            const languageCode = (navigator.language || 'ru').split('-')[0]
            player.setOption('captions', 'track', { languageCode })
            request.sent = true
          }
        }
        if (enabled !== request.enabled) {
          if (elapsed < 2000) return
          // Some iframe versions keep returning their initial track even after
          // applying a change. Keep the inverse action available for this clip.
          if (available || request.sent) assumed = request.enabled
          else if (elapsed < 4000) return
          else unavailable = true
        }
        request = null
      }
      if (assumed === enabled) assumed = undefined
      if (available) unavailable = false
      if (unavailable || (!available && Array.isArray(tracks) && !player.loadModule)) {
        return publish('CaptionsUnavailable')
      }
      publish((assumed === undefined ? enabled : assumed) ? 'CaptionsOn' : 'CaptionsOff')
    } catch (error) {
      request = null
      publish('CaptionsUnavailable')
    }
  }

  return {
    poll,
    request(enabled) {
      assumed = undefined
      request = { enabled, start: Date.now(), sent: false }
      try {
        if (!enabled) player.setOption('captions', 'track', {})
        else if (player.loadModule) player.loadModule('captions')
        poll()
      } catch (error) {
        request = null
        publish('CaptionsUnavailable')
      }
    },
  }
}
