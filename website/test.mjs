import {readFileSync, readdirSync, statSync} from 'node:fs'
import {join} from 'node:path'
import {fileURLToPath} from 'node:url'
import assert from 'node:assert/strict'
import {runInNewContext} from 'node:vm'
process.chdir(fileURLToPath(new URL('.',import.meta.url)))
const base = new URL(process.argv[2] || 'https://example.invalid/Somna/')
const ageSource = 'https://doi.org/10.1016/j.sleh.2014.12.010'
const guideSources = {
  continuity: ['https://pubmed.ncbi.nlm.nih.gov/28346153/'],
  routine: [
    'https://pmc.ncbi.nlm.nih.gov/articles/PMC8503839/',
    'https://pubmed.ncbi.nlm.nih.gov/39603689/'
  ]
}
const guideIds = ['diary','zones','moon','continuity','habits','reminders','sounds','stats','routine','widgets','drive','files','sharing','receive','watch']
const guideText = {
  ru: {
    widgets: ['Сон сегодня','Моя неделя'],
    habits: ['Самочувствие и привычки','от 1 до 5'],
    sounds: ['категорию звука','Храп'],
    sharing: ['пригласите каждого отдельно'],
    receive: ['Выберите одного человека']
  },
  en: {
    widgets: ['Sleep today','My week'],
    habits: ['Wellbeing and habits','from 1 to 5'],
    sounds: ['sound category','Snoring'],
    sharing: ['invite each person separately'],
    receive: ['Choose one person']
  }
}
const html = new Map()
const pages = ['','privacy/','terms/','guide/','invite/']
const files = readdirSync('dist',{recursive:true}).filter(s=>statSync(join('dist',s)).isFile())
const allowed = ['night.webp','en.png','ru.png','somna.svg','Manrope-OFL.txt','manrope-cyrillic-wght-normal.woff2','manrope-latin-wght-normal.woff2','style.css','invite.js']
assert.ok(files.includes('invite/index.html'), 'Missing invitation page')
assert.deepEqual(files.filter(s=>!s.endsWith('index.html')&&s!=='.nojekyll').sort(),allowed.map(x=>'assets/'+x).sort())
for(const lang of ['ru','en']){
  const prefix = lang === 'ru'?'':'en/'
  for(const page of pages) {
    const path = prefix + page
    const s = readFileSync('dist/'+path+'index.html','utf8')
    assert.ok(s.includes('<html lang="'+lang+'">'))
    assert.equal(s.match(/<h1>/g)?.length,1)
    const script = '<script src="'+(lang==='ru'?'../':'../../')+'assets/invite.js" defer></script>'
    if(page==='invite/'){
      assert.ok(s.includes(script) && s.includes('id="open-somna" hidden'))
      assert.ok(s.includes("connect-src 'none'") && s.includes('name="referrer" content="no-referrer"'))
    }
    assert.doesNotMatch(page==='invite/' ? s.replace(script,'') : s,/<form|<script|mailto:|\b[\w.-]+@[\w.-]+\.[a-z]+|\/Users\/|client_secret|[Ёё]|—/)
    assert.match(s,/Somna/)
    assert.match(s,/<title>[^<]*Somna Free[^<]*<\/title>/)
    if(['guide/','privacy/','terms/'].includes(page))assert.ok(s.includes('Somna Free 1.11.3'),path+' version')
    assert.ok(s.includes('href="https://github.com/viktorykalinina/Somna/releases/latest"'))
    const addr = new URL(path,base)
    html.set(addr.pathname,s)
    const urls=[...s.matchAll(/href="([^"]+)"/g)].map(x=>new URL(x[1],addr).href)
    for(const target of ['', 'privacy/', 'terms/'])assert.ok(urls.includes(new URL(prefix+target,base).href))
    assert.ok(urls.includes(new URL((lang==='ru'?'en/':'')+page,base).href))
    if(page==='privacy/' || page==='terms/') assert.ok(s.includes('datetime="2026-12-31"'),path+' update date')
    if(page==='privacy/') for(const item of ['drive.appdata','drive.file','Limited Use','Health Connect','Android Keystore','AES-256-GCM','Google API Services User Data Policy','GitHub Pages','id="delete"','id="contact"'])assert.ok(s.includes(item),item)
    if(page==='privacy/' || page==='guide/') {
      const moon = s.match(/<section id="moon">([\s\S]*?)<\/section>/)?.[1]
      const moonLabels = lang==='ru' ? ['Использовать примерное местоположение','прошлых дат','памяти'] : ['Use approximate location','past dates','memory']
      if(page==='privacy/') moonLabels.push(...(lang==='ru'?['0,5 градуса','шести часов','восьми секунд','GPS']:['0.5 degree','six hours','eight seconds','GPS']))
      assert.ok(s.includes('href="#moon"'),path+' moon navigation')
      for(const label of moonLabels) assert.ok(moon?.includes(label),path+' moon information '+label)
      const zones = s.split('<section id="'+(page==='guide/'?'zones':'diary')+'">')[1]?.split('</section>')[0]
      assert.ok(zones?.includes('UTC'),path+' time zones')
      if(page==='guide/') {
        const zoneLabels = lang==='ru'?['Сохранить момент и длительность','Оставить время на часах']:['Keep the same instant and duration','Keep the local clock time']
        for(const label of zoneLabels) assert.ok(zones.includes(label),path+' zone selector '+label)
        assert.ok(s.includes(lang==='ru'?'Открыть главный экран':'Open home screen'),path+' widget placement')
        assert.ok(s.includes(lang==='ru'?'календарь Somna':'Somna calendar'),path+' date selection')
      }
      const checkInRules = lang==='ru' ? {
        reminders: ['Напоминания о сне','07:00','10:00','21:00','не чаще одного раза в день','Сна не было','больше трех дней','открытия','самочувствия'],
        [page==='guide/'?'habits':'local']: ['дату пробуждения','от 1 до 5','Пропустить','Сон уже сохранен'],
        [page==='guide/'?'watch':'health']: ['Фоновый доступ','фоновое чтение Health Connect','нулем шагов','трех минут','Отсутствие данных не означает покой'],
        sounds: ['Круглые сутки','Включить режим „Круглые сутки“','без часов','короче 15 минут','удаляет','ровно 15 минут','с самого начала','зашифрованном виде','при следующем чтении архива','По расписанию','отдельного согласия','днем','только при выключенном экране','запись возобновляется','телефон заблокирован','При разблокировке','ручная запись начнется, когда экран погаснет','Включение экрана завершает ручную запись','не возобновляется автоматически','экран должен полностью погаснуть','Always On Display','короткими шорохами','уведомления, звонка или будильника','не запрашивает доступ к чтению уведомлений','Смахивание уведомления не останавливает запись','Стоп']
      } : {
        reminders: ['Sleep reminders','07:00','10:00','21:00','at most one reminder','No sleep','more than three consecutive days','until you open','wellbeing'],
        [page==='guide/'?'habits':'local']: ['date you woke up','from 1 to 5','Skip','already saved'],
        [page==='guide/'?'watch':'health']: ['Background access','Health Connect background reading','zero steps','three minutes','Missing data does not indicate rest'],
        sounds: ['All day','Enable all-day mode','without a watch','less than 15 minutes','deletes','exactly 15 minutes','from the start','encrypted','next time it reads the archive','Schedule','separate consent','during the day','only while the screen is off','recording resumes','the phone is locked','Unlocking the phone','manual recording starts when the screen turns off','Turning on the screen ends the session','will not restart automatically','screen must be fully off','Always On Display','brief rustling','notification sound, ringtone or alarm','does not request permission to read notifications','Swiping away the notification does not stop recording','Stop']
      }
      for(const [id, labels] of Object.entries(checkInRules)){
        assert.ok(s.includes('href="#'+id+'"'),path+' navigation #'+id)
        const section = s.split('<section id="'+id+'">')[1]?.split('</section>')[0]
        for(const label of labels) assert.ok(section?.includes(label),path+' #'+id+' '+label)
      }
      const sound = s.match(/<section id="sounds">([\s\S]*?)<\/section>/)?.[1]
      const soundText = lang==='ru'
        ? ['12 часов','15 секунд','30 суток','23:00','07:00','Автозапись','микрофон выключен','Сохранить навсегда','Сохраненные','за все даты','после подтверждения','Android 10','Opus','с потерями','без потерь']
        : ['12 hours','15 seconds','30 days','23:00','07:00','Automatic recording','microphone stays off','Keep forever','Saved','across all dates','you confirm','Android 10','Opus','lossy','lossless']
      for(const label of soundText) assert.ok(sound?.includes(label),path+' sound information '+label)
      assert.doesNotMatch(sound,/180|7 суток|7 days|только вручную|only after you manually|не прерывают ручную запись|does not interrupt manual recording/)
      if(page==='guide/') {
        assert.ok(sound.includes(lang==='ru'?'7 дней':'7-day'),path+' weekly summary')
        const diary = s.match(/<section id="diary">([\s\S]*?)<\/section>/)?.[1]
        assert.ok(diary?.includes(lang==='ru'?'«Засыпание», нажмите «0 минут»':'Time to fall asleep, then tap 0 minutes'),path+' default delay button')
      }
      assert.ok(sound?.includes(lang==='ru'?'прежний локальный архив звуков':'old sound archive'),path+' archive retention')
      assert.ok(s.includes('href="#sounds"'),path+' sound navigation')
    }
    if(page==='privacy/') {
      assert.ok(s.includes('id="local"') && s.includes('href="#local"'),lang+' private data')
      for (const id of ['local','sounds']) {
        const section = s.split('<section id="'+id+'">')[1]?.split('</section>')[0]
        assert.ok(section?.includes(lang==='ru'?'только на телефоне':'only on your phone'),lang+' private storage #'+id)
        assert.ok(section.includes('Google'),lang+' backup exclusions #'+id)
      }
    }
    if(page==='guide/') {
      assert.ok(urls.includes(ageSource),lang+' guide sleep duration source')
      for (const [id, sources] of Object.entries(guideSources)) {
        const section = s.split('<section id="'+id+'">')[1]?.split('</section>')[0]
        for (const href of sources) assert.ok(section?.includes('href="'+href+'"'),lang+' guide #'+id+' source '+href)
      }
      assert.deepEqual([...s.matchAll(/<section id="([^"]+)">/g)].map(m=>m[1]),guideIds,lang+' guide sections')
      for(const [id, labels] of Object.entries(guideText[lang])){
        const section = s.split('<section id="'+id+'">')[1]?.split('</section>')[0]
        for(const label of labels) assert.ok(section?.includes(label),lang+' guide #'+id+' '+label)
      }
      for(const anchor of guideIds){
        assert.ok(s.includes('id="'+anchor+'"') && s.includes('href="#'+anchor+'"'),lang+' guide #'+anchor)
      }
    }
  }
}
assert.equal(files.length,html.size+allowed.length+1)
let links=0
for(const [page,s] of html) {
  const ids = [...s.matchAll(/ id="([^"]+)"/g)].map(x=>x[1])
  assert.equal(new Set(ids).size,ids.length)
  for(const [,attr,link] of s.matchAll(/(href|src)="([^"]+)"/g)){
    const url = new URL(link,new URL(page,base))
    if(url.origin!==base.origin){
      assert.equal(attr,'href')
      assert.ok(url.href===ageSource || Object.values(guideSources).flat().includes(url.href) || ['https://github.com','https://developers.google.com','https://docs.github.com'].includes(url.origin))
      continue
    }
    assert.ok(url.pathname.startsWith(base.pathname),link)
    const asset = url.pathname.slice(base.pathname.length)
    assert.ok(files.includes(asset) || html.has(url.pathname),link)
    if(url.hash)assert.ok(html.get(url.pathname).includes('id="'+url.hash.slice(1)+'"'),link)
    links++
  }
}
// Only an explicit tap may launch the app. No network or storage APIs in the sandbox.
const code=readFileSync('dist/assets/invite.js','utf8')
for(const hash of ['#15_Demo-invite', '', '#x,y', '#a%2Fb', '#x;end', '#a?b=2','#'+ 'a'.repeat(257)]){
  const open={hidden:true,removeAttribute(key){delete this[key]}}, language=[{},{}]
  runInNewContext(code,{
    addEventListener:(name)=>assert.equal(name,'hashchange'),
    location:Object.freeze({hash}),
    document:{
      getElementById:id=>{assert.equal(id,'open-somna');return open},
      querySelectorAll:s=>{assert.equal(s,'.lang a');return language}
    }
  },{timeout:500})
  if(hash==='#15_Demo-invite'){
    assert.equal(open.href,'intent://invite/15_Demo-invite#Intent;scheme=somna;package=app.somna;end')
    assert.equal(open.hidden,false)
    assert.ok(language.every(a=>a.hash===hash))
  }else{
    assert.equal(open.href,undefined)
    assert.ok(open.hidden && language.every(a=>!a.hash))
  }
}
if(process.argv[2]){
  for(const file of files.filter(f=>f!=='.nojekyll')){
    const url = new URL(file.replace(/index\.html$/,''),base)
    const response = await fetch(url,{redirect:'error',signal:AbortSignal.timeout(20000)})
    assert.equal(response.status,200,url.href)
    const data=Buffer.from(await response.arrayBuffer())
    assert.ok(data.equals(readFileSync(join('dist',file))),url.href)
    console.log(response.status,url.pathname)
  }
}
console.log('OK',html.size,'pages,',links,'internal links,',files.length,'files')
