import {readFileSync, mkdirSync, writeFileSync, copyFileSync} from 'node:fs'
import {fileURLToPath} from 'node:url'
import {copy} from './content/copy.mjs'

process.chdir(fileURLToPath(new URL('.', import.meta.url)))
const policy = JSON.parse(readFileSync('content/privacy.json', 'utf8'))
const assets = ['night.webp','en.png','ru.png','somna.svg','Manrope-OFL.txt',
  'manrope-cyrillic-wght-normal.woff2','manrope-latin-wght-normal.woff2','style.css','invite.js']
const icons = [
  '<rect x="3" y="5" width="18" height="16" rx="3"/><path d="M7 2v5m10-5v5M3 10h18"/>',
  '<rect x="2" y="13" width="4.5" height="8" rx="1.3"/><rect x="9.75" y="8" width="4.5" height="13" rx="1.3"/><rect x="17.5" y="2" width="4.5" height="19" rx="1.3"/>',
  '<path d="M6.6 10V7.5a5.4 5.4 0 1 1 10.8 0V10"/><rect x="3" y="10" width="18" height="12" rx="3"/>'
]
const icon = i => '<svg viewBox="0 0 24 24" aria-hidden="true" width="44" height="44" fill="none" stroke="currentColor" stroke-linecap="round" stroke-width="1.8">'+icons[i]+'</svg>'
const escape = s => s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;')
const route = (lang,page) => (lang === 'en' ? 'en/' : '') + (page === 'home' ? '' : page + '/')
const url = (target, label, attr='') => `<a href="${target}"${attr}>${label}</a>`
const google = 'Google API Services User Data Policy'
const source = 'https://github.com/viktorykalinina/Somna'
const githubPrivacy = 'https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement'
const nsf = 'National Sleep Foundation (NSF)'
const accessible = p => escape(p)
  .replace(google, url('https://developers.google.com/terms/api-services-user-data-policy',google))
  .replace(nsf, url('https://doi.org/10.1016/j.sleh.2014.12.010', nsf))
const policyIds = ['overview','diary','moon','local','reminders','sounds','screen','health','drive','sharing','connections','google','storage','manage','delete']
function render(lang, page) {
  const t = copy[lang], path = route(lang, page)
  const root = '../'.repeat(path.split('/').length-1) || './'
  const link = p => root + route(lang, p)
  const files = root+'assets/'
  const home = page === 'home'
  const invite = page === 'invite'
  const name = home ? 'Somna Free - '+t.title+' '+t.sub : t[page]+' | Somna Free'
  const sections = {
    guide: t.guideSections,
    privacy: [...policy[lang].map((v,i)=>({...v,id:policyIds[i]})), {...t.host,id:'site'},t.contact],
    terms: [...t.termsSections,t.contact]
  }[page]
  const description = invite ? t.inviteText : home || page === 'guide' ? t.description : sections[0].paragraphs[0]
  const brand = `<a class="brand" href="${link('home')}" aria-label="Somna · ${t.home}"><img src="${files}somna.svg" alt="" width="40" height="41">Somna</a>`
  const switcher = ['ru','en'].map(l=>url(root+route(l,page), l.toUpperCase(),` lang="${l}" hreflang="${l}" aria-label="${l==='ru'?'Русский':'English'}"${l===lang?' aria-current="page"':''}`)).join('<span aria-hidden="true">/</span>')
  const nav = `<header class="wrap bar">${brand}
    <nav aria-label="${t.menu}">${url(link('guide'),t.how)}${url(link('privacy'),t.data)}
    <span class="lang">${switcher}</span></nav></header>`
  const footer = `<footer><div class="wrap foot">${brand}<div>${url(source+'/releases/latest',t.download)}${url(source,t.source)}${url(link('privacy'),t.privacy)}${url(link('terms'),t.terms)}</div></div></footer>`
  function landing() {
    const targets = [link('guide')+'#diary',link('guide')+'#stats',link('privacy')]
    return `<main id="main"><div class="sky">${nav}
      <div class="wrap hero"><div class="copy"><h1>${t.title}<br>${t.sub}</h1>
      <p>${t.intro}</p>${url(link('guide'),t.guide,' class="cta"')}</div>
      <div class="device"><img width="1080" height="2400" src="${files}${lang}.png" alt="${t.alt}" fetchpriority="high"></div></div>
      </div><section class="wrap features" aria-label="${t.topics}">
      ${t.cards.map(([title,desc],i)=>`<article><h2>${url(targets[i], icon(i)+title)}</h2><p>${desc}</p></article>`).join('')}
      </section></main>`
  }
  function invitation() {
    return `<div class="sky brief">${nav}</div><main id="main" class="wrap invitation">
      <h1>${t.invite}</h1>
      <p>${t.inviteText}</p>
      <a class="cta" id="open-somna" hidden>${t.open}</a>
      <p>${t.inviteHelp}</p>
      ${url(source+'/releases/latest',t.download,' class="install"')}
    </main>`
  }
  function documentPage() {
    const updated = page==='privacy' ? '<time datetime="2026-12-31">'+t.privacyUpdated+'</time>'
      : page==='terms' ? '<time datetime="2026-12-31">'+t.updated+'</time>' : ''
    const parts = sections.map(s=>({...s,id:s.id || (s===t.contact?'contact':'section-'+sections.indexOf(s))}))
    return `<div class="sky brief">${nav}</div><main id="main" class="wrap doc">
      <h1>${t[page]}</h1>
      ${updated}
      <div class="columns"><aside><nav aria-label="${t.contents}"><h2>${t.contents}</h2>
      ${parts.map(s=>url('#'+s.id,escape(s.title))).join('')}</nav></aside>
      <article>${parts.map(s=>`<section id="${s.id}"><h2>${escape(s.title)}</h2>
      ${s.paragraphs.map(p=>'<p>'+accessible(p)+'</p>').join('')}
      ${(s.sources||[]).map(([href,label])=>'<p>'+url(escape(href),escape(label))+'</p>').join('')}${s.id==='site'?url(githubPrivacy,t.hostLink):''}</section>`).join('')}
      <div class="endlink">${url(link('home'),t.home)}${page==='privacy'?url(link('terms'),t.terms):url(link('privacy'),t.privacy)}</div></article>
      </div></main>`
  }
  return `<!DOCTYPE html>
<html lang="${lang}"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
${invite?`<meta name="robots" content="noindex">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; base-uri 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self'; connect-src 'none'; form-action 'none'">
<script src="${files}invite.js" defer></script>`:''}
<meta name="referrer" content="no-referrer"><meta name="theme-color" content="#13132f">
<meta name="description" content="${escape(description)}">
<title>${escape(name)}</title>
<link rel="icon" href="${files}somna.svg" type="image/svg+xml">
<link rel="alternate" hreflang="en" href="${root+route('en',page)}">
<link rel="alternate" hreflang="ru" href="${root+route('ru',page)}">
${home?'<link rel="preload" as="image" href="'+files+'night.webp">':''}
<link rel="stylesheet" href="${files}style.css"></head>
<body><a class="skip" href="#main">${t.skip}</a>
${home?landing():invite?invitation():documentPage()}
${footer}
</body></html>\n`
}
mkdirSync('dist/assets',{recursive:true})
for(const name of assets) copyFileSync('assets/'+name,'dist/assets/'+name)
for(const lang of ['ru','en']) for(const page of ['home','guide','privacy','terms','invite']){
  const dir='dist/'+route(lang,page)
  mkdirSync(dir,{recursive:true})
  writeFileSync(dir+'index.html',render(lang,page).replace(/[ \t]+$/gm,""))
}
writeFileSync('dist/.nojekyll','')
