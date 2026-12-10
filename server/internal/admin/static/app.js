// Whereabouts admin panel — vanilla JS, no framework.
// Fetches /admin/api/* and renders tables. Actions POST JSON.

let CFG = null;
const SUB = {
  status: 'Server health, storage, and row counts across all tables.',
  users: 'Every account with its identity, registration date, and live sessions.',
  groups: 'All sharing groups with their key versions and member counts.',
  sessions: 'Active sessions — each row is one logged-in device.',
  shares: 'Time-limited location shares and their expiry state.',
  push: 'The notification fan-out queue — place alerts, battery alerts, status changes.',
  config: 'Server-wide settings. Saved values apply to all clients immediately, no restart needed.',
  log: 'The most recent requests hitting this server.',
  maint: 'Purges, backups, and global session control.',
};
const $ = s => document.querySelector(s);
const esc = s => { const d = document.createElement('div'); d.textContent = s ?? ''; return d.innerHTML; };
const tr19 = s => esc((s || '').slice(0, 19));
const fmtB = n => { if (!n) return '0 B'; const u = ['B','KB','MB','GB']; let i = 0; while (n >= 1024 && i < 3) { n /= 1024; i++; } return n.toFixed(1) + ' ' + u[i]; };

async function api(p, opt = {}) {
  const r = await fetch('/admin/api/' + p, {
    ...opt,
    headers: { 'Content-Type': 'application/json', ...(opt.headers || {}) },
  });
  if (r.status === 401) { showLogin(); throw new Error('unauthorized'); }
  return r;
}
const j = async (p, o) => await (await api(p, o)).json();

function flash(ok, t) {
  const f = $('#flash'); f.textContent = t; f.className = ok ? '' : 'e'; f.style.display = 'block';
  setTimeout(() => f.style.display = 'none', 3000);
}
function showLogin() { $('#login').style.display = 'block'; }
function tbl(head, rows) {
  return `<table><tr>${head.map(h => `<th>${h}</th>`).join('')}</tr>` +
    (rows.length ? rows.join('') : `<tr><td colspan="${head.length}" style="color:var(--dim)">none</td></tr>`) + '</table>';
}

// ---- views ----
const V = {
  status: async () => {
    const h = await j('health'); const s = await j('stats');
    document.getElementById('ver').textContent = 'v' + (h.version || '?');
    const cards = [['Version', esc(h.version)], ['Uptime', esc(h.uptime)], ['Database', fmtB(h.dbBytes)],
      ['Accounts', s.users ?? 0], ['Sessions', s.sessions ?? 0], ['Groups', s.groups ?? 0],
      ['Members', s.group_members ?? 0], ['Locations', s.locations ?? 0]];
    $('#view').innerHTML =
      `<div class="st">${cards.map(([k, v]) => `<div><div class="k">${k}</div><div class="v">${v}</div></div>`).join('')}</div>` +
      '<h3>All tables</h3>' +
      tbl(['table', 'rows'], Object.entries(s).sort().map(([k, v]) => `<tr><td class="mono">${esc(k)}</td><td>${v}</td></tr>`)) +
      '<p class="note">This console reads metadata and ciphertext only. User data is end-to-end encrypted on devices — nothing on the server can reveal locations, names, or group contents.</p>';
  },

  users: async () => {
    const us = await j('users');
    $('#view').innerHTML = '<h2>Accounts</h2>' +
      tbl(['identity (opaque)', 'registered', 'sessions', 'devices', 'codes', 'actions'],
        us.map(u => `<tr><td class="mono">${esc(u.email)}</td><td class="mono">${tr19(u.registered)}</td>
          <td>${u.sessions}</td><td>${u.devices}</td><td>${u.codes}</td>
          <td><button onclick="uDetail('${esc(u.id)}')">detail</button>
          <button onclick="revoke('${esc(u.id)}')">revoke sessions</button>
          <button class="danger" onclick="delUser('${esc(u.id)}')">delete</button></td></tr>`)) +
      '<div id="ud"></div>';
  },

  groups: async () => {
    const gs = await j('groups');
    $('#view').innerHTML = '<h2>Groups</h2>' +
      tbl(['group id', 'owner', 'plan', 'key version', 'members', 'created', 'actions'],
        gs.map(g => `<tr><td class="mono">${esc(g.id)}</td><td class="mono">${esc(g.owner.slice(0, 12))}…</td>
          <td>${esc(g.plan)}</td><td>${g.groupKeyVersion}</td><td>${g.members}</td><td class="mono">${tr19(g.created)}</td>
          <td><button onclick="gDetail('${esc(g.id)}')">detail</button>
          <button class="danger" onclick="delGroup('${esc(g.id)}')">delete</button></td></tr>`)) +
      '<div id="gd"></div>';
  },

  sessions: async () => {
    const ss = await j('sessions');
    $('#view').innerHTML = '<h2>Sessions</h2>' +
      '<p><button class="danger" onclick="revokeAll()">Revoke all sessions</button> every device must log in again</p>' +
      tbl(['user id', 'identity (opaque)', 'expires'],
        ss.map(s => `<tr><td class="mono">${esc(s.userId.slice(0, 12))}…</td>
          <td class="mono">${esc(s.email)}</td><td class="mono">${tr19(s.expiry)}</td></tr>`));
  },

  shares: async () => {
    const ss = await j('shares');
    $('#view').innerHTML = '<h2>Timed shares</h2>' +
      tbl(['share id', 'owner', 'created', 'expires', 'state', 'actions'],
        ss.map(s => `<tr><td class="mono">${esc(s.id)}</td><td class="mono">${esc(s.owner.slice(0, 12))}…</td>
          <td class="mono">${tr19(s.created)}</td><td class="mono">${tr19(s.expiresAt)}</td>
          <td>${s.expired ? '<span class="badge r">expired</span>' : '<span class="badge g">live</span>'}</td>
          <td><button onclick="delShare('${esc(s.id)}')">delete</button></td></tr>`));
  },

  push: async () => {
    const n = await j('notifications');
    $('#view').innerHTML = '<h2>Push queue</h2>' +
      tbl(['type', 'importance', 'content (ciphertext prefix)', 'created'],
        n.map(x => `<tr><td class="mono">${esc(x.type)}</td><td>${esc(x.importance)}</td>
          <td class="mono">${esc(x.content)}</td><td class="mono">${tr19(x.created)}</td></tr>`));
  },

  config: async () => {
    CFG = await j('config'); const p = CFG.plans[0] || {};
    const row = (l, input) => `<div class="row"><label style="min-width:260px">${l}</label>${input}</div>`;
    const num = (k, l, h) => row(l, `<input type="number" id="p-${k}" value="${p[k] ?? 0}">` + (h ? `<span class="hint">${h}</span>` : ''));
    const chk = (k, l) => row(l, `<input type="checkbox" id="p-${k}" ${p[k] ? 'checked' : ''}>`);
    $('#view').innerHTML = '<h2>Configuration</h2>' +
      '<h3>Access</h3>' +
      row('Email login', `<input type="checkbox" id="c-mail" ${CFG.emailEnabled ? 'checked' : ''}>`) +
      row('Registration open', `<input type="checkbox" id="c-reg" ${CFG.registrationOpen !== false ? 'checked' : ''}>`) +
      row('Maintenance mode', `<input type="checkbox" id="c-maint" ${CFG.maintenanceMode ? 'checked' : ''}>`) +
      row('Session TTL (days)', `<input type="number" id="c-ttl" value="${CFG.sessionTTLDays}">`) +
      '<h3>Integrations</h3>' +
      row('Geocoder URL', `<input type="text" id="c-photo" value="${esc(CFG.photonURL)}" style="width:320px">`) +
      row('MapTiler token', `<input type="text" id="c-mtok" value="${esc(CFG.mapTilerToken || '')}" style="width:280px">`) +
      row('Max share duration (hours)', `<input type="number" id="c-hours" value="${CFG.maxShareHours ?? 72}">`) +
      '<h3>Plan limits</h3>' +
      ['groupsLimit|Groups', 'membersLimit|Members', 'devicesLimit|Devices', 'placesLimit|Places',
       'privacyZonesLimit|Privacy zones', 'personalPlacesLimit|Personal places',
       'paralinoIdsLimit|Personal codes', 'personalDevicesLimit|Personal devices']
        .map(x => { const [k, l] = x.split('|'); return num(k, l, ''); }).join('') +
      num('historyDaysLimit', 'Group history retention', 'days, -1 = unlimited') +
      num('personalHistoryDaysLimit', 'Personal history retention', 'days, -1 = unlimited') +
      '<h3>Features</h3>' +
      ['hasLocationRequests|Location requests', 'hasOngoingRealtime|Ongoing realtime',
       'hasSharingAlerts|Sharing alerts', 'hasLowBatteryAlerts|Low battery alerts',
       'hasPersonalSpace|Personal space']
        .map(x => { const [k, l] = x.split('|'); return chk(k, l); }).join('') +
      '<p><button class="primary" onclick="saveCfg()">Save configuration</button> applies immediately to all clients</p>';
  },

  log: async () => {
    const lines = await j('log');
    $('#view').innerHTML = '<h2>Request log</h2>' +
      `<div class="logbox">${lines.map(l => esc(l.Time.slice(11, 19) + '  ' + l.Text)).join('\n') || 'no requests yet'}</div>` +
      '<p><button onclick="V.log()">Refresh</button></p>';
  },

  maint: async () => {
    $('#view').innerHTML = '<h2>Maintenance</h2>' +
      '<h3>Purge</h3><p><button onclick="doPurge()">Purge expired shares and sessions</button></p>' +
      '<h3>Backup</h3><p><button onclick="doBackup()">Write database backup</button> ' +
      '<span class="hint">VACUUM INTO — written next to the database file</span></p>' +
      '<h3>Sessions</h3><p><button class="danger" onclick="revokeAll()">Revoke all sessions</button></p>';
  },

  userDetail: async (id) => {
    const d = await j('user/detail?id=' + id);
    document.getElementById('ud').innerHTML = '<h3>Account detail</h3>' +
      tbl(['property', 'value'], Object.entries(d).map(([k, v]) => `<tr><td class="mono">${esc(k)}</td><td>${v}</td></tr>`));
    document.getElementById('ud').scrollIntoView();
  },

  groupDetail: async (id) => {
    const d = await j('group/detail?id=' + id);
    document.getElementById('gd').innerHTML = '<h3>Group detail</h3>' +
      tbl(['collection', 'rows'], Object.entries(d).filter(([k]) => k !== 'id')
        .map(([k, v]) => `<tr><td class="mono">${esc(k)}</td><td>${Array.isArray(v) ? v.length : 0}</td></tr>`));
    document.getElementById('gd').scrollIntoView();
  },
};

async function load() {
  const t = document.querySelector('.nav button.on')?.dataset.t || 'status';
  document.getElementById('pgt').textContent = t.charAt(0).toUpperCase() + t.slice(1);
  document.getElementById('pgs').textContent = SUB[t] || '';
  try { await V[t](); } catch (e) { if (e.message !== 'unauthorized') flash(false, e.message); }
}
function saveCfg() {
  const p = CFG.plans[0] || {};
  ['groupsLimit','membersLimit','devicesLimit','placesLimit','privacyZonesLimit',
   'personalPlacesLimit','paralinoIdsLimit','personalDevicesLimit','historyDaysLimit','personalHistoryDaysLimit']
    .forEach(k => { const el = document.getElementById('p-' + k); if (el) p[k] = parseInt(el.value) || 0; });
  ['hasLocationRequests','hasOngoingRealtime','hasSharingAlerts','hasLowBatteryAlerts','hasPersonalSpace']
    .forEach(k => { const el = document.getElementById('p-' + k); if (el) p[k] = el.checked; });
  CFG.emailEnabled = document.getElementById('c-mail').checked;
  CFG.registrationOpen = document.getElementById('c-reg').checked;
  CFG.maintenanceMode = document.getElementById('c-maint').checked;
  CFG.sessionTTLDays = parseInt(document.getElementById('c-ttl').value) || 90;
  CFG.photonURL = document.getElementById('c-photo').value;
  CFG.mapTilerToken = document.getElementById('c-mtok').value;
  CFG.maxShareHours = parseInt(document.getElementById('c-hours').value) || 72;
  j('config', { method: 'POST', body: JSON.stringify(CFG) })
    .then(() => flash(true, 'Configuration saved — applied to all clients immediately'))
    .catch(e => flash(false, e.message));
}
async function revoke(id) { await j('users/revoke', { method: 'POST', body: JSON.stringify({ userId: id }) }); flash(true, 'Sessions revoked'); load(); }
async function revokeAll() { if (!confirm('Revoke ALL sessions? Every device must log in again.')) return;
  const r = await j('sessions/revoke', { method: 'POST' }); flash(true, 'Revoked ' + r.revoked + ' sessions'); load(); }
async function delUser(id) { if (!confirm('Delete this account? All its data is cascaded.')) return;
  await j('users/delete', { method: 'POST', body: JSON.stringify({ userId: id }) }); flash(true, 'Account deleted'); load(); }
async function delGroup(id) { if (!confirm('Delete this group? Full cascade.')) return;
  await j('groups/delete', { method: 'POST', body: JSON.stringify({ id }) }); flash(true, 'Group deleted'); load(); }
async function delShare(id) { await j('shares/delete', { method: 'POST', body: JSON.stringify({ id }) }); flash(true, 'Share deleted'); load(); }
async function doPurge() { const r = await j('purge', { method: 'POST' }); flash(true, 'Purged ' + r.shares + ' shares, ' + r.sessions + ' sessions'); }
async function doBackup() { const r = await j('backup', { method: 'POST' }); flash(true, 'Backup written: ' + r.file); }

function uDetail(id) { V.users ? V.userDetail(id) : null; }
function gDetail(id) { V.groupDetail(id); }

// ---- boot ----
document.getElementById('nav').addEventListener('click', e => {
  if (e.target.tagName !== 'BUTTON') return;
  document.querySelectorAll('.nav button').forEach(b => b.classList.toggle('on', b === e.target));
  load();
});
async function tryLoad() {
  try { await j('stats'); } catch (e) { showLogin(); return; }
  load();
}
tryLoad();
