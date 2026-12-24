// No LAN listener or external DNS: simulate a separate browser origin using only loopback sockets.
const http = require('node:http')
const https = require('node:https')
const net = require('node:net')
const { once } = require('node:events')
const { readFileSync } = require('node:fs')
const { execFileSync } = require('node:child_process')
const { createHash, X509Certificate } = require('node:crypto')

async function network(mode, dir, port) {
  const local = '127.0.0.1'
  const backend = 'http://' + local + ':' + port
  if (!mode) return { base: backend, options: {}, close() {} }
  const options = {}
  let server, base
  const forward = (req, res) => {
    if (req.headers.host !== new URL(base).host) { res.writeHead(403).end(); return }
    const url = new URL(req.url, base)
    const upstream = http.request({
      hostname: local, port, path: url.pathname + url.search, headers: req.headers, method: req.method,
    }, r => {
      res.writeHead(r.statusCode, r.headers)
      r.pipe(res)
    })
    upstream.on('error', () => res.writeHead(503).end())
    req.pipe(upstream)
  }
  if (mode === 'tls') {
    execFileSync('openssl', ['req','-x509','-newkey','rsa:2048','-nodes','-days','1',
      '-subj','/CN=127.0.0.1','-addext','subjectAltName=IP:127.0.0.1',
      '-keyout','key.pem','-out','cert.pem'], {cwd:dir,stdio:'ignore'})
    const cert = readFileSync(dir+'/cert.pem')
    const key = readFileSync(dir+'/key.pem')
    server = https.createServer({key,cert},forward)
    const spki = new X509Certificate(cert).publicKey.export({format:'der',type:'spki'})
    options.args = ['--ignore-certificate-errors-spki-list='+createHash('sha256').update(spki).digest('base64')]
  } else if (mode === 'lan') {
    server = http.createServer(forward)
    base = 'http://192.168.10.50:9123'
    // Chromium tunnels its WS handshake through the forward proxy.
    server.on('connect', (req,socket,head) => {
      if (req.url !== new URL(base).host) return socket.destroy()
      const upstream = net.connect(port,local,() => {
        socket.write('HTTP/1.1 200 Connection Established\r\n\r\n')
        upstream.write(head)
        socket.pipe(upstream).pipe(socket)
      })
      upstream.on('error',()=>socket.destroy())
      socket.on('error',()=>upstream.destroy())
    })
  } else throw Error('Expected tls or lan')

  server.on('upgrade',(req,socket,head)=>{
    if (req.headers.host !== new URL(base).host) return socket.destroy()
    const upstream = net.connect(port,local,()=>{
      const url = new URL(req.url,base)
      upstream.write('GET '+url.pathname+url.search+' HTTP/1.1\r\n')
      for (const [key,value] of Object.entries(req.headers)) upstream.write(key+': '+value+'\r\n')
      upstream.write('\r\n')
      upstream.write(head)
      socket.pipe(upstream).pipe(socket)
    })
    upstream.on('error',()=>socket.destroy())
    socket.on('error',()=>upstream.destroy())
  })
  server.listen(0,local)
  await once(server,'listening')
  if (mode==='tls') base='https://'+local+':'+server.address().port
  else options.proxy={server:'http://'+local+':'+server.address().port}
  return {base,options,close(){server.close();server.closeAllConnections()}}
}
module.exports = network
