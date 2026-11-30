/* RoutePH admin panel. Uses the helpers from app.js (api, el, toast, run, when, MODES, $, $$). */
const ADM = { tab: 'dashboard', tree: [], destId: null, draft: null, cTab: 'reported', upd: null };

function openAdmin() { show('viewAdmin', false); adminTab(ADM.tab || 'dashboard'); }
$('#admNav').addEventListener('click', (e) => { const b = e.target.closest('button'); if (b) adminTab(b.dataset.tab); });
$('#admLogout').addEventListener('click', (e) => { e.preventDefault(); logout(); });

function adminTab(t) {
  ADM.tab = t;
  $$('#admNav button').forEach((b) => b.classList.toggle('active', b.dataset.tab === t));
  const m = $('#admMain'); m.innerHTML = ''; window.scrollTo(0, 0);
  const view = { dashboard: admDashboard, routes: admRoutes, comments: admComments, updates: admUpdates, users: admUsers }[t];
  Promise.resolve(view(m)).catch((e) => toast(e.message, true));
}
const ctx = (x) => `${x.routeTitle || 'Route'} to ${x.destination}`;
const hdr = (t) => el('h1', { className: 'adm-h', textContent: t });

/* ------------------------------------------------------------------ dashboard */
async function admDashboard(m) {
  m.append(hdr('Dashboard'));
  const s = await api('/admin/stats');
  m.append(el('div', { className: 'stats' }, ...[['Commuters', s.users], ['Comments', s.comments], ['Reported', s.reported], ['Routes', s.routes]]
    .map(([l, v]) => el('div', { className: 'stat' }, el('b', { textContent: v }), el('span', { textContent: l })))));

  const left = el('div', { className: 'panel' }, el('div', { className: 'ph' }, el('h3', { textContent: 'Latest comments' })));
  s.latest.forEach((x) => left.append(el('div', { className: 'prow' },
    el('span', { textContent: `@${x.user} commented on ${ctx(x)}` }), el('time', { textContent: when(x.at) }))));
  if (!s.latest.length) left.append(el('p', { className: 'pempty', textContent: 'No comments yet.' }));

  const right = el('div', { className: 'panel' }, el('div', { className: 'ph' }, el('h3', { textContent: 'Needs review' }),
    el('span', { className: 'cpill', textContent: s.reported + ' reported' })));
  s.needsReview.forEach((x) => {
    const b = el('button', { className: 'sbtn sm', textContent: 'Review' });
    b.addEventListener('click', () => { ADM.cTab = 'reported'; adminTab('comments'); });
    right.append(el('div', { className: 'prow' }, el('span', { textContent: `@${x.user} commented on ${ctx(x)}` }), b));
  });
  if (!s.needsReview.length) right.append(el('p', { className: 'pempty', textContent: 'Nothing to review.' }));
  m.append(el('div', { className: 'two' }, left, right));
}

/* ------------------------------------------------------------------ routes */
async function admRoutes(m) {
  ADM.tree = await api('/admin/routes');
  if (!ADM.tree.some((d) => d.id === ADM.destId)) { ADM.destId = ADM.tree[0] ? ADM.tree[0].id : null; ADM.draft = null; }
  drawRoutes(m);
}
const curDest = () => ADM.tree.find((d) => d.id === ADM.destId);

function drawRoutes(m) {
  m.innerHTML = '';
  m.append(hdr('Manage Route'));
  const left = el('div', { className: 'rleft' }), right = el('div', { className: 'rright' });
  m.append(el('div', { className: 'rgrid' }, left, right));

  left.append(el('h4', { className: 'acap', textContent: 'DESTINATIONS' }));
  ADM.tree.forEach((d) => {
    const b = el('button', { className: 'abox' + (d.id === ADM.destId ? ' sel' : '') }, document.createTextNode(d.name + ' '), el('span', { textContent: `(${d.routes.length})` }));
    b.addEventListener('click', () => { ADM.destId = d.id; ADM.draft = null; drawRoutes(m); });
    left.append(b);
  });
  const add = el('button', { className: 'abox add', textContent: '+ Add destination' });
  add.addEventListener('click', () => {
    const input = el('input', { placeholder: 'Destination name', maxLength: 50 });
    const ok = el('button', { className: 'sbtn blue', textContent: 'Add', type: 'submit' });
    const no = el('button', { className: 'sbtn', textContent: 'Cancel', type: 'button' });
    const f = el('form', { className: 'addrow' }, input, ok, no);
    add.replaceWith(f); input.focus();
    no.addEventListener('click', () => f.replaceWith(add));
    f.addEventListener('submit', (e) => {
      e.preventDefault();
      run(ok, async () => { const r = await api('/admin/destination', { name: input.value }); ADM.destId = r.id; ADM.draft = null; toast('Destination added.'); admRoutes(m); });
    });
  });
  left.append(add);

  const d = curDest();
  if (d) {
    const del = el('button', { className: 'linkdanger', textContent: `Delete destination "${d.name}"` });
    del.addEventListener('click', () => {
      if (!confirm(`Delete ${d.name}, all its routes and their comments? This cannot be undone.`)) return;
      run(del, async () => { await api('/admin/destination/delete', { id: d.id }); ADM.destId = null; toast('Destination deleted.'); admRoutes(m); });
    });
    left.append(el('h4', { className: 'acap', textContent: d.name.toUpperCase() + ' ROUTES' }));
    d.routes.forEach((r) => {
      const b = el('button', { className: 'abox route' + (ADM.draft && ADM.draft.id === r.id ? ' sel' : '') }, document.createTextNode(r.title + ' '), el('span', { textContent: r.steps.length + (r.steps.length === 1 ? ' step' : ' steps') }));
      b.addEventListener('click', () => {
        ADM.draft = { id: r.id, destinationId: d.id, title: r.title, summary: r.summary, steps: r.steps.map((s) => ({ ...s })) };
        drawRoutes(m);
      });
      left.append(b);
    });
    const addR = el('button', { className: 'abox add', textContent: '+ Add route' });
    addR.addEventListener('click', () => { ADM.draft = { id: 0, destinationId: d.id, title: '', summary: '', steps: [{ text: '', mode: 'walk' }] }; drawRoutes(m); });
    left.append(addR, del);
  }
  left.append(el('p', { className: 'acaption', textContent: 'Edit destinations, routes and steps' }));
  drawEditor(right, m);
}

function drawEditor(box, m) {
  box.innerHTML = '';
  const dr = ADM.draft;
  if (!dr) { box.append(el('div', { className: 'ecard hint', textContent: 'Select a route to edit it, or add a new one.' })); return; }
  const lab = (t) => el('label', { className: 'elab', textContent: t });
  const title = el('input', { value: dr.title, placeholder: 'e.g. First Route', maxLength: 100 });
  const summary = el('input', { value: dr.summary, placeholder: 'e.g. PUP Sta. Mesa, LRT-2, LRT-1, Monumento, Bulacan', maxLength: 255 });
  title.addEventListener('input', () => (dr.title = title.value));
  summary.addEventListener('input', () => (dr.summary = summary.value));

  const steps = el('div', { className: 'esteps' });
  dr.steps.forEach((s, i) => {
    const t = el('input', { value: s.text, placeholder: 'Describe this step', maxLength: 255 });
    t.addEventListener('input', () => (s.text = t.value));
    const sel = el('select', { className: 'msel' }, ...Object.entries(MODES).map(([k, v]) => el('option', { value: k, textContent: v[0], selected: k === s.mode })));
    sel.addEventListener('change', () => (s.mode = sel.value));
    const x = el('button', { className: 'xbtn', textContent: '×', type: 'button', title: 'Remove step', disabled: dr.steps.length === 1 });
    x.addEventListener('click', () => { dr.steps.splice(i, 1); drawEditor(box, m); });
    steps.append(el('div', { className: 'estep' }, el('span', { className: 'num', textContent: i + 1 }), t, sel, x));
  });
  const addS = el('button', { className: 'sbtn', textContent: '+ Add Step', type: 'button' });
  addS.addEventListener('click', () => { dr.steps.push({ text: '', mode: 'walk' }); drawEditor(box, m); box.querySelectorAll('.estep input').item(dr.steps.length - 1).focus(); });

  const save = el('button', { className: 'sbtn blue', textContent: 'Save Change' });
  save.addEventListener('click', () => run(save, async () => {
    const r = await api('/admin/route/save', dr);
    toast('Route saved.'); ADM.tree = await api('/admin/routes');
    const d = curDest(), saved = d && d.routes.find((x) => x.id === r.id);
    ADM.draft = saved ? { id: saved.id, destinationId: d.id, title: saved.title, summary: saved.summary, steps: saved.steps.map((s) => ({ ...s })) } : null;
    drawRoutes(m);
  }));
  const cancel = el('button', { className: 'sbtn', textContent: 'Cancel' });
  cancel.addEventListener('click', () => { ADM.draft = null; drawRoutes(m); });
  const actions = el('div', { className: 'eactions' });
  if (dr.id) {
    const del = el('button', { className: 'sbtn red', textContent: 'DELETE ROUTE' });
    del.addEventListener('click', () => {
      if (!confirm(`Delete "${dr.title}" and its comments? This cannot be undone.`)) return;
      run(del, async () => { await api('/admin/route/delete', { id: dr.id }); ADM.draft = null; toast('Route deleted.'); admRoutes(m); });
    });
    actions.append(del);
  }
  actions.append(el('span', { className: 'grow' }), cancel, save);
  box.append(el('div', { className: 'ecard' }, lab('Route Name'), title, lab('Route Summary'), summary,
    el('h4', { className: 'acap', textContent: 'STEPS' }), steps, addS, actions));
}

/* ------------------------------------------------------------------ comments */
async function admComments(m) {
  const data = await api('/admin/comments?tab=' + ADM.cTab);
  m.innerHTML = ''; m.append(hdr('Moderate comments'));
  const tabs = el('div', { className: 'ptabs' }, ...[['reported', `Reported (${data.counts.reported})`], ['all', 'All'], ['removed', 'Removed']].map(([k, l]) => {
    const b = el('button', { className: ADM.cTab === k ? 'on' : '', textContent: l });
    b.addEventListener('click', () => { ADM.cTab = k; admComments(m).catch((e) => toast(e.message, true)); });
    return b;
  }));
  m.append(tabs);

  const card = el('div', { className: 'cmcard' });
  data.items.forEach((c) => {
    const info = el('div', { className: 'cinfo' },
      el('div', {}, el('b', { className: 'cuser', textContent: '@' + c.user }), el('span', { className: 'cctx', textContent: ' on ' + ctx(c) }),
        c.banned ? el('span', { className: 'cpill gray', textContent: 'Banned' }) : ''),
      el('div', { className: 'ctext', textContent: c.text }),
      el('div', { className: 'creasons' }, ...c.reasons.map((r) => el('span', { className: 'rchip', textContent: r }))));
    const btn = (label, cls, fn) => { const b = el('button', { className: 'sbtn ' + cls, textContent: label }); b.addEventListener('click', () => run(b, async () => { await fn(); admComments(m); })); return b; };
    const acts = el('div', { className: 'cacts' });
    if (ADM.cTab === 'removed') acts.append(btn('Restore', '', async () => { await api('/admin/comment/restore', { id: c.id }); toast('Comment restored.'); }));
    else {
      if (ADM.cTab === 'reported') acts.append(btn('Keep', '', async () => { await api('/admin/comment/keep', { id: c.id }); toast('Comment kept.'); }));
      acts.append(btn('Remove', 'red', async () => { await api('/admin/comment/remove', { id: c.id }); toast('Comment removed.'); }));
      const ban = btn('Ban User', '', async () => {
        if (!confirm(`Ban @${c.user}? They will be signed out and cannot log in again, and this comment is removed.`)) return;
        await api('/admin/user/ban', { userId: c.userId, commentId: c.id }); toast('User banned.');
      });
      ban.disabled = c.banned; acts.append(ban);
    }
    card.append(el('div', { className: 'crow' }, info, acts));
  });
  if (!data.items.length) card.append(el('p', { className: 'pempty', textContent: ADM.cTab === 'reported' ? 'No reported comments. All clear!' : 'Nothing here.' }));
  m.append(card, el('p', { className: 'acaption', textContent: { reported: 'Review reported comments', all: 'All visible comments', removed: 'Comments removed by an admin' }[ADM.cTab] }));
}

/* ------------------------------------------------------------------ updates */
const UPD_TYPES = [['advisory', 'Service advisory'], ['route_change', 'Route change'], ['general', 'General update']];
const freshUpd = () => ({ type: 'advisory', title: '', details: '', routes: [], route: '', change: '', effective: '', banner: true, notify: false });

async function admUpdates(m) {
  ADM.tree = await api('/admin/routes');
  if (!ADM.upd) ADM.upd = freshUpd();
  drawUpdates(m, await api('/admin/updates'));
}
function routeChoices() {
  return ADM.tree.flatMap((d) => d.routes.map((r) => ({ key: `${d.name}:${r.no}`, label: `${d.name} - ${r.title}` })));
}
function drawUpdates(m, list) {
  m.innerHTML = ''; m.append(hdr('Post an update'));
  const u = ADM.upd, card = el('div', { className: 'ucard' });
  const field = (label, node) => { card.append(el('label', { className: 'elab', textContent: label }), node); return node; };
  const bind = (node, key) => { node.addEventListener('input', () => (u[key] = node.value)); return node; };

  card.append(el('h4', { className: 'acap', textContent: 'TYPE' }));
  card.append(el('div', { className: 'tpills' }, ...UPD_TYPES.map(([k, l]) => {
    const b = el('button', { className: 'tpill' + (u.type === k ? ' on' : ''), textContent: l, type: 'button' });
    b.addEventListener('click', () => { u.type = k; drawUpdates(m, list); });
    return b;
  })));

  const choices = routeChoices();
  if (u.type === 'advisory') {
    field('Title', bind(el('input', { value: u.title, placeholder: 'Short headline', maxLength: 150 }), 'title'));
    field('Details', bind(el('textarea', { value: u.details, placeholder: 'What change, when and what commuters should do', rows: 3 }), 'details'));
    card.append(el('label', { className: 'elab', textContent: 'Affected Routes' }));
    card.append(el('div', { className: 'chkgrid' }, ...choices.map((c) => {
      const cb = el('input', { type: 'checkbox', checked: u.routes.includes(c.key) });
      cb.addEventListener('change', () => { u.routes = cb.checked ? [...u.routes, c.key] : u.routes.filter((x) => x !== c.key); });
      return el('label', { className: 'chk' }, cb, el('i'), document.createTextNode(c.label));
    })));
  } else if (u.type === 'route_change') {
    if (!u.route && choices[0]) u.route = choices[0].key;
    const sel = el('select', { className: 'fsel' }, ...choices.map((c) => el('option', { value: c.key, textContent: c.label, selected: c.key === u.route })));
    sel.addEventListener('change', () => (u.route = sel.value));
    field('Route to change', sel);
    field('What change', bind(el('input', { value: u.change, placeholder: 'Step change', maxLength: 200 }), 'change'));
    field('Effective From', bind(el('input', { type: 'date', value: u.effective }), 'effective'));
    field('Details', bind(el('textarea', { value: u.details, placeholder: 'Describe what change commuters should know about', rows: 3 }), 'details'));
  } else {
    field('Title', bind(el('input', { value: u.title, placeholder: 'Short headline', maxLength: 150 }), 'title'));
    field('Message', bind(el('textarea', { value: u.details, placeholder: 'What do you want all the commuters to know', rows: 4 }), 'details'));
    card.append(el('h4', { className: 'acap', textContent: 'AUDIENCE' }), el('p', { className: 'ahint', textContent: 'Sent to all commuters. No route needs to be selected.' }));
    [['banner', 'Show in the Latest update banner on the home screen'], ['notify', 'Send as a notification']].forEach(([k, l]) => {
      const cb = el('input', { type: 'checkbox', checked: u[k] });
      cb.addEventListener('change', () => (u[k] = cb.checked));
      card.append(el('label', { className: 'chk wide' }, cb, el('i'), document.createTextNode(l)));
    });
  }

  const pub = el('button', { className: 'sbtn blue big', textContent: 'Publish Update' });
  pub.addEventListener('click', () => run(pub, async () => {
    const body = { type: u.type, details: u.details };
    if (u.type === 'advisory') Object.assign(body, { title: u.title, routes: u.routes.join(',') });
    else if (u.type === 'route_change') {
      const c = choices.find((x) => x.key === u.route);
      Object.assign(body, { title: 'Route change: ' + (c ? c.label : ''), routes: u.route, change: u.change, effectiveFrom: u.effective });
    } else Object.assign(body, { title: u.title, banner: u.banner, notify: u.notify });
    await api('/admin/update', body);
    toast('Update published.'); ADM.upd = freshUpd(); admUpdates(m);
  }));
  card.append(el('div', { className: 'pubrow' }, pub));
  m.append(card, el('p', { className: 'acaption', textContent: 'Appears in the Updates tab and the home banner' }));

  m.append(el('h2', { className: 'adm-h2', textContent: 'Published updates' }));
  const box = el('div', { className: 'cmcard' });
  list.forEach((a) => {
    const del = el('button', { className: 'sbtn red sm', textContent: 'Delete' });
    del.addEventListener('click', () => {
      if (!confirm(`Delete "${a.title}"?`)) return;
      run(del, async () => { await api('/admin/update/delete', { id: a.id }); toast('Update deleted.'); admUpdates(m); });
    });
    box.append(el('div', { className: 'crow' },
      el('div', { className: 'cinfo' },
        el('div', {}, el('span', { className: 'rchip', textContent: (UPD_TYPES.find((t) => t[0] === a.type) || [, 'Update'])[1] }), el('b', { className: 'cuser', textContent: ' ' + a.title })),
        el('div', { className: 'ctext', textContent: a.body }),
        el('div', { className: 'cctx', textContent: `${when(a.at, true)}${a.banner ? ' · banner' : ''}${a.notify ? ' · notification' : ''}` })),
      el('div', { className: 'cacts' }, del)));
  });
  if (!list.length) box.append(el('p', { className: 'pempty', textContent: 'No updates yet.' }));
  m.append(box);
}

/* ------------------------------------------------------------------ users */
async function admUsers(m) {
  m.append(hdr('Users'));
  const users = await api('/admin/users');
  const search = el('input', { className: 'usearch', placeholder: 'Search name or email…' });
  const card = el('div', { className: 'cmcard' });
  m.append(search, card);
  const draw = () => {
    const q = search.value.trim().toLowerCase(); card.innerHTML = '';
    const rows = users.filter((u) => !q || u.name.toLowerCase().includes(q) || u.email.toLowerCase().includes(q));
    rows.forEach((u) => {
      const banned = !!u.banned, admin = u.role === 'admin';
      const b = el('button', { className: 'sbtn' + (banned ? '' : ' red'), textContent: banned ? 'Unban' : 'Ban User', disabled: admin });
      b.addEventListener('click', () => {
        if (!banned && !confirm(`Ban @${u.name}? They will be signed out and cannot log in again.`)) return;
        run(b, async () => { await api(banned ? '/admin/user/unban' : '/admin/user/ban', { userId: u.id }); toast(banned ? 'User unbanned.' : 'User banned.'); admUsers(clear(m)); });
      });
      card.append(el('div', { className: 'crow' },
        el('div', { className: 'cinfo' },
          el('div', {}, el('b', { className: 'cuser', textContent: '@' + u.name }), admin ? el('span', { className: 'rchip', textContent: 'Admin' }) : '',
            banned ? el('span', { className: 'cpill gray', textContent: 'Banned' }) : (!u.verified && !admin ? el('span', { className: 'cpill gray', textContent: 'Unverified' }) : '')),
          el('div', { className: 'cctx', textContent: `${u.email} · ${u.comments} comments · joined ${when(u.at, true)}` })),
        el('div', { className: 'cacts' }, b)));
    });
    if (!rows.length) card.append(el('p', { className: 'pempty', textContent: 'No users found.' }));
  };
  search.addEventListener('input', draw); draw();
}
function clear(m) { m.innerHTML = ''; return m; }
