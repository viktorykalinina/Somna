'use strict'

// The invitation stays after #. Do not contact Drive or open an app on page load.
function displayInvitation() {
  const open = document.getElementById('open-somna')
  const hash = location.hash
  const valid = /^#[A-Za-z0-9_-]{1,256}$/.test(hash)
  for (const link of document.querySelectorAll('.lang a')) link.hash = valid ? hash : ''
  open.hidden = !valid
  if (valid) open.href = 'intent://invite/' + hash.slice(1) + '#Intent;scheme=somna;package=app.somna;end'
  else open.removeAttribute('href')
}

displayInvitation()
addEventListener('hashchange', displayInvitation)
