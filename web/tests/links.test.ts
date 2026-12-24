import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readFileSync } from 'node:fs'
import { parseLink, readShare } from '../src/domain/links.ts'

const id = 'kXYiU_JCYtU'
const youtube = 'https://youtu.be/' + id
const share = (values: Record<string, string>) => readShare(new URLSearchParams(values))

test('direct videos: one identifier, ignore sharing tokens and playlist context', () => {
  const clean = 'https://www.youtube.com/watch?v=' + id
  for (const raw of [youtube + '?si=test', clean + '&list=LL', 'https://m.youtube.com/shorts/' + id,
    'https://music.youtube.com/watch?v=' + id]) {
    assert.deepEqual(parseLink(raw), { source: 'youtube', id, isLive: false, url: clean })
  }
})
test('reject unsupported services in pasted and shared links', () => {
  for (const url of ['https://music.yandex.ru/track/19100109',
    'https://music.yandex.ru/album/3147750/track/19100109?utm_source=share']) {
    assert.equal(parseLink(url), null)
    assert.equal(share({ url }).link, null)
    assert.equal(share({ text: 'Трек ' + url }).link, null)
    assert.equal(share({ url: youtube, text: url }).link, null)
  }
})
test('reject non-links, ambiguous videos, collections, lookalikes and credentials', () => {
  for (const raw of ['Numb', 'https://youtube.com/watch?v=short', 'https://youtube.com/watch?v=' + id + '&v=' + id,
    'https://youtube.com/playlist?list=LL', 'http://youtu.be/' + id,
    'https://youtube.com.evil.example/watch?v=' + id, 'https://user@youtu.be/' + id,
    'https://youtu.be:444/' + id, 'https://youtu.be/' + id + '/a', youtube + ' ' + youtube]) {
    assert.equal(parseLink(raw), null, raw)
  }
})
test('Android share: caption plus link, repeated link, no URL or multiple URLs', () => {
  assert.equal(share({ text: 'Слушай: «https://music.youtube.com/watch?v=' + id + '»' }).link?.id, id)
  assert.equal(share({ url: youtube, text: 'Numb ' + youtube + '?si=test' }).link?.id, id)
  assert.equal(share({ text: 'Слушай Numb' }).link, null)
  assert.equal(share({ text: youtube + ' https://example.org/' }).link, null)
  assert.deepEqual(share({ text: youtube, title: 'Numb' }).fields, ['text', 'title'])
})
test('Android share: a single canonical video survives any field, captions and repeated fields', () => {
  const clean = 'https://www.youtube.com/watch?v=' + id
  for (const field of ['title', 'text', 'url']) {
    const params = new URLSearchParams()
    params.append(field, 'Клип\n' + youtube + '?si=secret&t=30')
    params.append(field, clean)
    assert.equal(readShare(new URLSearchParams(params.toString())).link?.url, clean)
    params.append(field, 'https://youtu.be/5qZQEq_C3vc')
    assert.equal(readShare(params).link, null)
  }
})
test('manifest maps share inputs to a non-mutating route with two install icons', () => {
  const manifest = JSON.parse(readFileSync(new URL('../public/manifest.webmanifest', import.meta.url), 'utf8'))
  assert.equal(manifest.display, 'standalone')
  assert.equal(manifest.id, '/')
  assert.equal(manifest.start_url, '/')
  assert.equal(manifest.scope, '/')
  assert.deepEqual(manifest.related_applications, [{ platform: 'webapp', url: '/manifest.webmanifest' }])
  assert.deepEqual(manifest.share_target,
    { action: '/share', method: 'GET', enctype: 'application/x-www-form-urlencoded',
      params: { url: 'url', text: 'text', title: 'title' } })
  for (const size of [192, 512]) {
    const icon = manifest.icons.find((v: {sizes: string}) => v.sizes === size + 'x' + size)
    const raw = readFileSync(new URL('../public' + icon.src, import.meta.url))
    assert.equal(raw.readUInt32BE(16), size)
    assert.equal(raw.readUInt32BE(20), size)
  }
})

test('live links preserve their mode when shared alongside a regular link to the same ID', () => {
  const url = 'https://www.youtube.com/live/' + id
  for (const raw of [url, 'https://m.youtube.com/live/' + id + '/?si=test']) {
    assert.deepEqual(parseLink(raw), { source: 'youtube', id, isLive: true, url })
    assert.equal(share({ url: raw, text: youtube }).link?.url, url)
    assert.equal(share({ url: youtube, text: raw }).link?.url, url)
  }
  for (const raw of [url + '/x', 'https://youtube.com/@channel/live', 'https://youtube.com/live/short',
    'https://youtube.com.example.org/live/' + id, 'https://rutube.ru/live/' + id]) {
    assert.equal(parseLink(raw), null)
  }
})
