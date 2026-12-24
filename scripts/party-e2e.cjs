const { chromium, webkit, devices } = require('playwright')
const Ws = require('ws')
const fs = require('node:fs'),os = require('node:os'), path = require('node:path')
const { once } = require('node:events')
const { spawn } = require('node:child_process')
const { randomBytes } = require('node:crypto')
const assert = require('node:assert/strict')
const sleep = n => new Promise(r=>setTimeout(r,n))
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'vrubay-ui-'))
const jar=path.resolve('backend/build/libs/vrubay.jar')
async function test(){
 const pick = require('node:net').createServer().listen(0,'127.0.0.1')
 await once(pick,'listening')
 const port=pick.address().port
 await new Promise(resolve=>pick.close(resolve))
 const local='http://127.0.0.1:'+port
 const network=await require('./browser-network.cjs')(process.env.NETWORK_MODE,dir,port)
 const {base}=network
 const authority=new URL(base).host
 function request(path, headers={}, method='GET') {
   return new Promise((resolve,reject)=>{
     const req=require('node:http').request(local+path,{method,headers:{host:authority,...headers}},res=>{
       res.resume()
       resolve(res.statusCode)
     })
     req.on('error',reject)
     req.end()
   })
 }
 const env={...process.env,VRUBAY_BIND:'127.0.0.1',VRUBAY_PORT:String(port),VRUBAY_DB:dir+'/data/live.sqlite',VRUBAY_ORIGIN:base,VRUBAY_TITLES:'off'}
 const server=spawn('java',['-jar',jar],{cwd:dir,env,stdio:['ignore','ignore','inherit']})
 let browser,ws
 try{
  for (let i=0;i<80;i++) {
   if (await request('/health').catch(()=>0)===200)break
   await sleep(100)
  }
  assert.equal(await request('/health'),200)
  assert.equal(await request('/health',{host:'wrong.invalid'}),403)
  assert.equal(await request('/api/v2/info',{origin:'http://wrong.invalid'}),403)
  browser=process.env.WEBKIT ? await webkit.launch({headless:true}) : await chromium.launch({channel:process.env.CHROME_CHANNEL,headless:true,...network.options})
  const errors=[]
  async function page(device){
   const p=await browser.newPage({...devices[device]})
   p.setDefaultTimeout(10000)
   await p.addInitScript(() => {
     // Fail if any browser command still needs HTTPS-only randomUUID.
     Object.defineProperty(crypto,'randomUUID',{value:undefined})
   })
   p.on('pageerror',e=>errors.push(String(e)))
   await p.exposeFunction('reportPolicyViolation', directive => errors.push('CSP: '+directive))
   await p.addInitScript(() => document.addEventListener('securitypolicyviolation', event => {
     window.reportPolicyViolation(event.effectiveDirective)
   }))
   await p.route('https://i.ytimg.com/**',r=>r.abort())
   return p
  }
  const phones=await Promise.all([page('iPhone 13'),page('iPhone SE')])
  const [a,b]=phones
  const btn=(p,name)=>p.getByRole('button',{name,exact:true})
  const both=async fn=>Promise.all(phones.map(fn))
  const status=async txt=>both(p=>p.locator('.playing .eyebrow').filter({hasText:txt}).waitFor())
  const queue=async n=>both(p=>p.waitForFunction(count=>document.querySelectorAll('.queue li').length===count,n))
  const headers={authorization:'Bearer tv.'+randomBytes(32).toString('hex')}
  assert.equal(await request('/api/v2/tv/pair',headers,'POST'),200)
  const messages=[]
  async function connect(){
    ws=new Ws(local.replace('http','ws')+'/ws?version=2',{headers:{...headers,host:authority}})
    ws.on('message',msg=>messages.push(JSON.parse(msg)))
    await once(ws,'open')
  }
  const read=async type=>{
   for(let i=0;i<100;i++){
    const idx=messages.findIndex(m=>m.type===type)
    if(idx!==-1) return messages.splice(idx,1)[0]
    await sleep(50)
   }
   throw Error('missing '+type)
  }
  await connect()
  await both(async(p,i)=>{
    const response=await p.goto(base)
    assert.match(response.headers()['content-security-policy'], /frame-ancestors 'none'/)
    assert.equal(response.headers()['x-content-type-options'], 'nosniff')
    assert.equal(await p.evaluate(()=>window.isSecureContext), process.env.NETWORK_MODE !== 'lan')
    if (process.env.NETWORK_MODE==='lan') {
      assert.equal(await btn(p,'Установить').count(),0)
      assert.equal(await btn(p,'Вставить из буфера').count(),0)
    }
    await p.getByLabel('Имя',{exact:true}).fill(i?'Катя':'Дима')
    await btn(p,'Войти').click()
    await p.getByText('ТВ в сети',{exact:true}).waitFor()
    const session=(await p.context().cookies(base)).find(c=>c.name.includes('vrubay'))
    assert.ok(session?.httpOnly)
    assert.equal(session.secure, base.startsWith('https:'))
    assert.equal(session.sameSite,'Strict')
  })
  const add=async(p,id)=>{
    await p.locator('#url').fill('https://youtu.be/'+id)
    const result=p.waitForResponse(r=>r.url().endsWith('/requests'))
    await btn(p,'В очередь').click()
    const resp=await result
    assert.equal(resp.status(),200)
    return (await resp.json()).itemId
  }
  const send=(load,type,positionMs=0)=>ws.send(JSON.stringify({type,positionMs,durationMs:176000,itemId:load.playback.item.id,attemptId:load.playback.attemptId,partyId:load.partyId}))

  await a.goto(base+'/share?url='+encodeURIComponent('https://www.youtube.com/live/abcdefghijk?si=test'))
  await btn(a,'В очередь').waitFor()
  assert.equal(await a.getByRole('checkbox',{name:'Прямой эфир'}).count(),0)
  await btn(a,'В очередь').click()
  const one=await read('Load')
  assert.equal(one.playback.item.isLive,true)
  send(one,'Started',120000000)
  send(one,'Windowed')
  send(one,'CaptionsOn')
  const cc=async name=>both(p=>btn(p,name).waitFor())
  await cc('Выключить субтитры')
  await btn(a,'Выключить субтитры').click()
  assert.equal((await read('PlaybackCommand')).command.action,'CAPTIONS_OFF')
  send(one,'CaptionsOff')
  await cc('Включить субтитры')
  await btn(b,'Включить субтитры').click()
  assert.equal((await read('PlaybackCommand')).command.action,'CAPTIONS_ON')
  send(one,'CaptionsOn')
  await cc('Выключить субтитры')
  console.log('OK: CC synchronized between phones')
  await status('На телевизоре')
  await both(async p=>{
    await p.locator('.playing .live-badge').waitFor()
    assert.equal(await p.locator('.scrubber').count(),0)
    assert.equal(await p.locator('.transport button').count(),2)
    assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false)
  })
  await btn(b,'Пауза').click()
  assert.equal((await read('PlaybackCommand')).command.action,'PAUSE')
  send(one,'Paused')
  await status('На паузе')
  await btn(a,'Продолжить').click()
  assert.equal((await read('PlaybackCommand')).command.action,'PLAY')
  send(one,'Started')
  await status('На телевизоре')
  await add(b,'zbcdefghijk')
  await queue(1)

  send(one,'Ended',120000000)
  const vod=await read('Load')
  assert.ok(!vod.playback.item.isLive)
  send(vod,'Started',12000)
  await both(p=>p.locator('.scrubber').waitFor())
  await both(async p=>assert.equal(await p.locator('.tv-display.cc').count(),0))
  console.log('OK: live share, two phones, pause/play, end, VOD')
  const scrubber=p=>p.locator('.scrubber')
  const waitSeek=ms=>both(p=>p.waitForFunction(value=>Number(document.querySelector('.scrubber')?.value)===value,ms))
  await btn(a,'Вперёд на 10 секунд').click()
  const early=(await read('PlaybackCommand')).command
  assert.equal(early.action,'SEEK')
  await waitSeek(early.positionMs)
  await btn(b,'Вперёд на 10 секунд').click()
  const late=(await read('PlaybackCommand')).command
  assert.notEqual(early.commandId,late.commandId)
  assert.equal(late.positionMs,early.positionMs+10000)
  await waitSeek(late.positionMs)
  const applied=(cmd,ms)=>ws.send(JSON.stringify({type:'SeekApplied',commandId:cmd.commandId,
    positionMs:ms,attemptId:cmd.attemptId,itemId:cmd.itemId,partyId:vod.partyId}))
  applied(early,early.positionMs)
  send(vod,'Position',early.positionMs)
  applied(late,late.positionMs+400)
  await waitSeek(late.positionMs+400)
  console.log('OK: two concurrent seeks, confirmed position',base)
  await b.getByRole('link',{name:'История',exact:true}).click()
  await b.locator('.tracks .again').first().waitFor()
  await b.getByRole('link',{name:'Вечеринка',exact:true}).click()
  await scrubber(b).waitFor()
  await b.locator('#url').fill('https://youtu.be/abcdefghijk')
  await btn(b,'В очередь').click()
  await queue(1)
  await btn(a,'Следующий клип').click()
  const two=await read('Load')
  assert.equal(two.playback.item.isLive,false)
  send(two,'Live')
  await both(p=>p.locator('.playing .live-badge').waitFor())
  send(two,'Started')
  await status('На телевизоре')
  await b.locator('#url').fill('https://www.youtube.com/live/abcdefghijk')
  await btn(b,'В очередь').click()
  await queue(1)
  await btn(b,'Следующий клип').click()
  const archive=await read('Load')
  assert.equal(archive.playback.item.isLive,true)
  send(archive,'OnDemand')
  send(archive,'Started',43000)
  await both(p=>p.locator('.scrubber').waitFor())

  // One guest reorders the other guest’s clips while playback is paused from the second phone.
  assert.equal(await btn(a,'Завершить вечеринку').count(),0)
  const first=await add(b,'12345678901')
  const last=await add(b,'12345678902')
  await queue(2)
  const grip=a.locator('.grip').first()
  await a.setViewportSize({width:390,height:1100})
  await grip.hover()
  const rect=await grip.boundingBox()
  await a.mouse.down()
  await a.locator('li.moving').waitFor()
  await btn(b,'Пауза').click()
  assert.equal((await read('PlaybackCommand')).command.action,'PAUSE')
  send(archive,'Paused')
  await status('На паузе')
  assert.equal(await a.locator('li.moving').count(),1,'pause on another phone must not cancel reordering')
  const to=await a.locator('.queue li').last().boundingBox()
  await a.mouse.move(rect.x+10,to.y+to.height-5,{steps:5})
  await a.mouse.up()
  await both(p=>p.waitForFunction(([last,first])=>[...document.querySelectorAll('.queue li')].map(e=>e.dataset.id).join() === [last,first].join(),[last,first]))
  await a.locator('.queue li .more').first().click()
  await btn(a,'Убрать').click()
  await a.getByRole('dialog',{name:'Убрать из очереди?'}).getByRole('button',{name:'Убрать',exact:true}).click()
  await queue(1)
  await both(async p=>assert.equal(await p.locator('.queue li').getAttribute('data-id'),first))
  await btn(a,'Очистить').click()
  await a.getByRole('dialog',{name:'Очистить очередь?'}).getByRole('button',{name:'Очистить',exact:true}).click()
  await queue(0)
  await status('На паузе')
  console.log('OK: concurrent pause and drag, cross-guest removal and clear')
  assert.deepEqual(errors,[])
  console.log('OK: automatic live detection, skip, archive, no page errors')
 }finally{
  network.close()
  ws?.terminate()
  await browser?.close()
  server.kill()
  if(server.exitCode===null)await once(server,'exit')
  fs.rmSync(dir,{recursive:true,force:true})
 }
}
test().catch(error=>{console.error(error);process.exitCode=1})
