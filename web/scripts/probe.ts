import { parseLink } from '../src/domain/links.ts'

if (process.argv.length < 3) {
  console.error('npm run probe -- <URL> [URL ...]')
  process.exitCode = 1
}
for (const raw of process.argv.slice(2)) {
  const video = parseLink(raw)
  if (video) {
    console.log(JSON.stringify(video))
  } else {
    console.error('Нужна прямая HTTPS-ссылка на видео YouTube или YouTube Music.')
    process.exitCode = 1
  }
}
