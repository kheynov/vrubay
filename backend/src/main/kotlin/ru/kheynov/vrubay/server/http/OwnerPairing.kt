package ru.kheynov.vrubay.server.http

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

internal fun Route.ownerPairing() {
    get("/pair") {
        call.response.header("Content-Security-Policy",
            "default-src 'none'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'")
        call.respondText(pairPage, ContentType.Text.Html)
    }
    get("/confirm-owner.js") { call.respondText(pairScript, ContentType.Application.JavaScript) }
}

private const val pairPage = """<!doctype html><html lang="ru"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Врубай · Привязка</title><h1>Врубай</h1>
<p>Привязывайте только свой телефон. Это даст ему управление очередью и вечеринкой.</p>
<button id="pair" disabled>Сделать это устройство владельцем</button>
<p id="status" role="status"></p><script src="/confirm-owner.js"></script></html>"""

private const val pairScript = """
const token = location.hash.slice(1)
history.replaceState(null, '', '/pair')
const button = document.getElementById('pair')
const message = document.getElementById('status')
button.disabled = !token
if (!token) message.textContent = 'Откройте ссылку из консоли сервера.'
button.style.clipPath = 'border-box'
button.style.outlineOffset = '-3px'
let pressed = false
document.onpointerdown = e => { pressed = e.target === button }
document.onpointercancel = () => { pressed = false }
button.onclick = async event => {
  if (event.detail && !pressed) return
  pressed = false
  button.disabled = true
  try {
    const response = await fetch('/api/v1/pairings/owner/confirm', {
      method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({token})
    })
    if (response.ok) location.replace('/')
    else message.textContent = 'Ссылка недействительна или истекла.'
  } catch {
    message.textContent = 'Проверьте связь с сервером.'
    button.disabled = false
  }
}
"""
