import assert from 'node:assert/strict'
import { test } from 'node:test'
import { isAndroidChrome } from '../src/platform/installTarget.ts'

const userAgent = 'Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/144.0.0.0 Mobile Safari/537.36'
const chrome = { platform: 'Android', brands: [{ brand: 'Chromium' }, { brand: 'Google Chrome' }] }

test('offer installation in Google Chrome on Android, not desktop or iOS', () => {
  assert.ok(isAndroidChrome({ userAgent, userAgentData: chrome }))
  for (const platform of ['macOS', 'Windows', 'Linux', 'iOS']) {
    assert.equal(isAndroidChrome({ userAgent, userAgentData: { ...chrome, platform } }), false)
  }
})

test('Chromium, unknown browsers and embedded WebViews do not get install controls', () => {
  for (const brand of ['Chromium', 'Yandex Browser', 'Microsoft Edge', 'Opera', 'Samsung Internet', 'Brave']) {
    assert.equal(isAndroidChrome({ userAgent, userAgentData: { platform: 'Android', brands: [{ brand }] } }), false)
  }
  for (const marker of ['YaBrowser/26', 'SamsungBrowser/27', 'EdgA/144', 'OPR/99', '; wv)']) {
    assert.equal(isAndroidChrome({ userAgent: userAgent + ' ' + marker, userAgentData: chrome }), false)
  }
  assert.equal(isAndroidChrome({ userAgent }), false)
  assert.equal(isAndroidChrome({ userAgent, userAgentData: { platform: 'Android' } }), false)
})
