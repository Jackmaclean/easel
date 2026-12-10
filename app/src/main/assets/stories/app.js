// Easel Stories: interactive stories written by the on-phone storyteller, every scene painted by Easel.
// Based on the Infinite Worlds clone. The player never writes a picture prompt.
'use strict';

const NATIVE = window.EaselStories || null;

const STYLES = [
  ['painted', 'Painted'], ['realistic', 'Realistic'], ['anime', 'Anime'],
  ['comic', 'Comic'], ['storybook', 'Storybook'], ['dark', 'Dark fantasy'],
];
const SHAPES = [['wide', 'Wide'], ['square', 'Square'], ['tall', 'Tall']];

const exampleWorlds = [
  {
    id: 'ex1', title: 'Seabreeze Café',
    description: 'You inherit a small café in a quiet coastal town. Help the locals, uncover secrets, and decide the café’s fate.',
    prompt: 'A cozy coastal café mystery in a small seaside town. The player is the new owner of the Seabreeze Café. Dylan is the handyman, Mrs. Jenkins was a friend of the previous owner, and some regulars act strangely. Goals: restore the café and solve the mystery of the previous owner’s disappearance.',
    character: 'Alex', look: 'young woman, short brown hair, green apron over a cream sweater', style: 'storybook',
  },
  {
    id: 'ex2', title: 'Last Train Home',
    description: 'You conduct the last train. Get the passengers home. A station appears where the tracks should end.',
    prompt: 'Night-time mystery on a late passenger train. The player is the conductor. Something is wrong with the tracks and a station appears that should not exist. Passengers have secrets. Goal: get everyone home safely or discover the truth.',
    character: 'the Conductor', look: 'middle-aged man, grey beard, navy conductor uniform and cap', style: 'painted',
  },
  {
    id: 'ex3', title: 'Dragon’s Toll',
    description: 'A dragon guards the only bridge. Its toll: one happy memory. Pay or take the long way?',
    prompt: 'High fantasy. The player is a traveler. An ancient dragon guards the only bridge over a deep gorge and demands one happy memory as toll. Paying or refusing has consequences. Other paths exist but are dangerous.',
    character: 'Rowan', look: 'young man, dark hair, worn brown cloak, leather satchel', style: 'painted',
  },
  {
    id: 'ex4', title: 'Powerthief',
    description: 'You can steal one power from anyone you touch — but it has a cost.',
    prompt: 'Urban fantasy in a modern city where some people have powers. The player can temporarily steal an ability by touching someone. Each theft has a cost. Goal: survive and decide how to use the power.',
    character: 'Kai', look: 'young man, black hair, grey hoodie, dark jeans', style: 'comic',
  },
];

// ------------------------------------------------------------------ state

const state = {
  worlds: [],        // the player's own worlds
  edits: {},         // per-world changes for example worlds (style, model, cast...)
  world: null,
  game: null,        // { worldId, turns: [], cast: {}, heroLook }
  storyteller: false,
  busy: false,
  tab: 'examples',
  editing: null,
};

const store = {
  get(k, d) { try { const v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { toast('Storage is full: delete an old story'); } },
  del(k) { try { localStorage.removeItem(k); } catch (e) {} },
};

function loadData() {
  state.worlds = store.get('es-worlds', []);
  state.edits = store.get('es-edits', {});
  state.storyteller = store.get('es-storyteller', false);
}
function saveWorlds() { store.set('es-worlds', state.worlds); store.set('es-edits', state.edits); }
function gameKey(id) { return 'es-game-' + id; }
function saveGame() { if (state.game) store.set(gameKey(state.game.worldId), state.game); }

function allWorlds() { return [...exampleWorlds.map(w => Object.assign({}, w, state.edits[w.id] || {})), ...state.worlds]; }
function findWorld(id) { return allWorlds().find(w => w.id === id); }
function updateWorld(id, change) {
  const own = state.worlds.find(w => w.id === id);
  if (own) Object.assign(own, change);
  else state.edits[id] = Object.assign(state.edits[id] || {}, change);
  saveWorlds();
  state.world = findWorld(id);
}

// ------------------------------------------------------------------ native calls

let jobN = 0;
const jobs = {};
function nativeCall(kind, payload, onProgress) {
  return new Promise((resolve, reject) => {
    const id = 'j' + (++jobN) + '_' + Date.now();
    jobs[id] = { resolve, reject, onProgress };
    if (!NATIVE) { mock(kind, id, payload); return; }
    if (kind === 'installLlm') NATIVE.installLlm(id, !!payload.smart);
    else NATIVE[kind](id, JSON.stringify(payload));
  });
}
window.easelProgress = (id, msg) => { const j = jobs[id]; if (j && j.onProgress) j.onProgress(msg); };
window.easelDone = (id, status, json) => {
  const j = jobs[id]; if (!j) return;
  delete jobs[id];
  let data = {};
  try { data = JSON.parse(json); } catch (e) {}
  if (status === 'ok') j.resolve(data); else j.reject(new Error(data.error || 'Something went wrong'));
};
function engineStatus() {
  if (!NATIVE) return { llm: true, models: 1, lcm: true, smart: false, fast: true };
  try { return JSON.parse(NATIVE.status()); } catch (e) { return { llm: false, models: 0 }; }
}

// Browser preview only (no phone): fake answers so the page can be tried on a computer.
function mock(kind, id, p) {
  setTimeout(() => {
    if (kind === 'turn') {
      easelDone(id, 'ok', JSON.stringify({
        narrative: p.opening ? `You stand at the start of ${p.world.title}. The air smells of rain.\n\nSomeone is watching you.` : `You try to ${p.action.toLowerCase()}. It does not go quite as planned.\n\nA door creaks somewhere behind you.`,
        choices: ['Look around', 'Call out', 'Walk away'], picture: 'a dim room, a wooden door, the hero, rain on the window, evening light',
        new_cast: {}, hero_look: '',
      }));
    } else if (kind === 'paint') {
      easelProgress(id, 'Painting 4/8');
      setTimeout(() => easelDone(id, 'error', JSON.stringify({ error: 'Pictures only work in the phone app' })), 600);
    } else easelDone(id, 'ok', '{}');
  }, 700);
}

// ------------------------------------------------------------------ helpers

const $ = id => document.getElementById(id);
function esc(s) { return String(s || '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
function paras(s) { return String(s || '').split(/\n\s*\n|\n/).map(p => p.trim()).filter(Boolean).map(p => `<p>${esc(p)}</p>`).join(''); }
let toastTimer = null;
function toast(msg) { const t = $('toast'); t.textContent = msg; t.classList.remove('hidden'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.add('hidden'), 2600); }
function dialog(text, buttons) {
  return new Promise(resolve => {
    $('dialog-text').textContent = text;
    const box = $('dialog-buttons'); box.innerHTML = '';
    buttons.forEach(([label, value, cls]) => {
      const b = document.createElement('button');
      b.className = cls || 'plain-btn'; b.textContent = label;
      b.onclick = () => { $('dialog').classList.add('hidden'); resolve(value); };
      box.appendChild(b);
    });
    $('dialog').classList.remove('hidden');
  });
}
const confirmBox = (text, yes = 'Yes') => dialog(text, [['Cancel', false], [yes, true, 'gold-btn']]);
function uid() { return Date.now().toString(36) + Math.random().toString(36).slice(2, 6); }

// ------------------------------------------------------------------ screens

function showScreen(id) {
  document.querySelectorAll('.screen').forEach(s => s.classList.remove('active'));
  $(id).classList.add('active');
  if (id === 'world-browser') renderWorldList();
  if (id === 'home-screen') renderStatus();
}

window.easelBack = () => {
  for (const m of ['viewer', 'dialog', 'game-menu', 'create-modal']) {
    if (!$(m).classList.contains('hidden')) { $(m).classList.add('hidden'); return true; }
  }
  if ($('game-screen').classList.contains('active')) { showScreen('world-browser'); return true; }
  if ($('world-browser').classList.contains('active')) { showScreen('home-screen'); return true; }
  return false;
};

function renderStatus() {
  const s = engineStatus();
  const box = $('status-box');
  const parts = [];
  if (!s.llm) {
    parts.push(`<b>The story AI is not on this phone yet.</b> It writes the story and tells Easel what to paint.
      <div class="row"><button class="gold-btn small" id="dl-fast">Get the fast one (875 MB)</button>
      <button class="plain-btn" id="dl-smart">Get the smart one (2.4 GB)</button></div>`);
  }
  if (s.models === 0) {
    parts.push(`<b>No picture models are installed.</b> Install one in Easel first.
      <div class="row"><button class="plain-btn" id="open-easel">Open Easel</button></div>`);
  }
  box.innerHTML = parts.join('<hr style="border:none;border-top:1px solid #ecd6a8;margin:12px 0">');
  box.classList.toggle('hidden', parts.length === 0);
  const dl = smart => async () => {
    box.innerHTML = '<div class="writing"><div class="spinner"></div><span id="dl-msg">Starting the download…</span></div>';
    try {
      await nativeCall('installLlm', { smart }, msg => { const m = $('dl-msg'); if (m) m.textContent = msg; });
      toast('Story AI installed');
    } catch (e) { toast('Download failed: ' + e.message); }
    renderStatus();
  };
  if ($('dl-fast')) $('dl-fast').onclick = dl(false);
  if ($('dl-smart')) $('dl-smart').onclick = dl(true);
  if ($('open-easel')) $('open-easel').onclick = () => NATIVE && NATIVE.openEasel();
}

function renderWorldList() {
  const list = $('world-list');
  list.innerHTML = '';
  const worlds = state.tab === 'examples' ? allWorlds().filter(w => w.id.startsWith('ex')) : state.worlds;
  if (worlds.length === 0) { list.innerHTML = '<p class="empty">No worlds yet. Tap “+ New” to make one.</p>'; return; }
  worlds.forEach(w => {
    const g = store.get(gameKey(w.id), null);
    const card = document.createElement('div');
    card.className = 'world-card';
    const styleName = (STYLES.find(s => s[0] === w.style) || STYLES[0])[1];
    card.innerHTML = `${g ? `<span class="badge">Turn ${g.turns.length}</span>` : ''}
      <h3>${esc(w.title)}</h3><p>${esc(w.description)}</p>
      <div class="meta">You play ${esc(w.character || 'yourself')} · ${styleName}</div>
      <div class="card-actions"></div>`;
    const actions = card.querySelector('.card-actions');
    const btn = (label, cls, fn) => { const b = document.createElement('button'); b.className = cls; b.textContent = label; b.onclick = e => { e.stopPropagation(); fn(); }; actions.appendChild(b); };
    if (g) {
      btn('Continue', 'gold-btn small', () => openGame(w, g));
      btn('Start over', 'plain-btn', async () => { if (await confirmBox('Start this story over? The current one is deleted.', 'Start over')) { deleteGame(w.id); startGame(w); } });
    } else btn('Start', 'gold-btn small', () => startGame(w));
    if (!w.id.startsWith('ex')) {
      btn('Edit', 'plain-btn', () => openCreate(w));
      btn('Delete', 'plain-btn', async () => {
        if (!await confirmBox(`Delete “${w.title}” and its story?`, 'Delete')) return;
        deleteGame(w.id);
        state.worlds = state.worlds.filter(x => x.id !== w.id); saveWorlds(); renderWorldList();
      });
    }
    card.onclick = () => g ? openGame(w, g) : startGame(w);
    list.appendChild(card);
  });
}

function deleteGame(worldId) {
  const g = store.get(gameKey(worldId), null);
  if (g && NATIVE) g.turns.forEach(t => t.pic && t.pic.file && NATIVE.deletePic(t.pic.file));
  store.del(gameKey(worldId));
}

// ------------------------------------------------------------------ create / edit a world

function chipRow(boxId, items, value) {
  const box = $(boxId); box.innerHTML = ''; box.dataset.value = value;
  items.forEach(([v, label]) => {
    const c = document.createElement('button');
    c.className = 'chip' + (v === value ? ' on' : ''); c.textContent = label; c.type = 'button';
    c.onclick = () => { box.dataset.value = v; box.querySelectorAll('.chip').forEach(x => x.classList.toggle('on', x === c)); };
    box.appendChild(c);
  });
}

function openCreate(w) {
  state.editing = w ? w.id : null;
  $('create-heading').textContent = w ? 'Edit world' : 'New world';
  $('world-title').value = w ? w.title : '';
  $('world-prompt').value = w ? w.prompt : '';
  $('world-hero').value = w ? (w.character || '') : '';
  $('world-look').value = w ? (w.look || '') : '';
  $('world-fast').checked = w ? w.fast !== false : true;
  chipRow('style-chips', STYLES, w ? w.style : 'painted');
  chipRow('shape-chips', SHAPES, w ? (w.shape || 'wide') : 'wide');
  $('create-modal').classList.remove('hidden');
}

function saveCreate() {
  const title = $('world-title').value.trim() || 'Untitled world';
  const prompt = $('world-prompt').value.trim();
  if (!prompt) { toast('Write a few lines about the setting first'); return; }
  const data = {
    title, prompt,
    description: prompt.slice(0, 140) + (prompt.length > 140 ? '…' : ''),
    character: $('world-hero').value.trim() || 'you',
    look: $('world-look').value.trim(),
    style: $('style-chips').dataset.value || 'painted',
    shape: $('shape-chips').dataset.value || 'wide',
    fast: $('world-fast').checked,
  };
  if (state.editing) {
    const old = state.worlds.find(x => x.id === state.editing);
    if (old && (old.style !== data.style)) data.model = '';   // new look: let Easel pick the model again
    Object.assign(old, data);
  } else {
    state.worlds.push(Object.assign({ id: 'w' + uid(), seed: Math.floor(Math.random() * 2e9), model: '' }, data));
  }
  saveWorlds();
  $('create-modal').classList.add('hidden');
  state.tab = 'yours';
  document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === 'yours'));
  renderWorldList();
}

// ------------------------------------------------------------------ the game

function worldForNative() {
  const w = state.world, g = state.game;
  return {
    title: w.title, premise: w.prompt, hero: w.character || 'you',
    hero_look: g.heroLook || w.look || '', cast: g.cast || {},
    style: w.style || 'painted', shape: w.shape || 'wide', fast: w.fast !== false,
    seed: w.seed || 4242, model: w.model || '',
  };
}

function openGame(w, g) {
  state.world = w; state.game = g;
  showScreen('game-screen');
  renderGame();
  // finish pictures that were waiting when the app closed
  g.turns.forEach((t, i) => { if (t.pic && (t.pic.status === 'painting' || t.pic.status === 'queued')) { t.pic.status = 'queued'; queuePaint(i); } });
}

async function startGame(w) {
  if (!w.seed) updateWorld(w.id, { seed: Math.floor(Math.random() * 2e9) });
  state.world = findWorld(w.id);
  state.game = { worldId: w.id, turns: [], cast: {}, heroLook: state.world.look || '' };
  showScreen('game-screen');
  await runTurn({ opening: true });
}

function history() {
  return state.game.turns.filter(t => t.narrative).map(t => ({ action: t.action || '', narrative: t.narrative }));
}

async function runTurn({ opening = false, action = '', note = '' }) {
  if (state.busy) return;
  const s = engineStatus();
  if (!s.llm) { toast('Install the story AI first (Home screen)'); showScreen('home-screen'); return; }
  state.busy = true;
  const turn = { id: uid(), action: opening ? null : action, note, narrative: '', status: 'writing' };
  const hist = history();
  state.game.turns.push(turn);
  renderGame();
  try {
    const r = await nativeCall('turn', { world: worldForNative(), history: hist, action, note, opening });
    turn.narrative = r.narrative || '…';
    turn.choices = r.choices || [];
    turn.tags = r.picture || '';
    turn.status = 'done';
    if (r.hero_look && !state.game.heroLook) state.game.heroLook = r.hero_look;
    if (r.new_cast) for (const [k, v] of Object.entries(r.new_cast)) if (!state.game.cast[k]) state.game.cast[k] = v;
    if (turn.tags && state.world.pictures !== false) turn.pic = { status: 'queued' };
    saveGame();
    renderGame();
    if (turn.pic) queuePaint(state.game.turns.length - 1);
  } catch (e) {
    turn.status = 'error'; turn.error = e.message;
    renderGame();
  } finally {
    state.busy = false;
    updateButtons();
  }
}

// one picture at a time, in turn order
const paintQueue = [];
let painting = false;
function queuePaint(index, redo = false) {
  const t = state.game.turns[index];
  if (!t) return;
  paintQueue.push({ gameId: state.game.worldId, turnId: t.id, redo });
  pumpPaint();
}
async function pumpPaint() {
  if (painting || paintQueue.length === 0) return;
  painting = true;
  const job = paintQueue.shift();
  const game = state.game && state.game.worldId === job.gameId ? state.game : store.get(gameKey(job.gameId), null);
  const index = game ? game.turns.findIndex(t => t.id === job.turnId) : -1;
  const t = index >= 0 ? game.turns[index] : null;
  if (!t || !t.tags) { painting = false; pumpPaint(); return; }
  const oldFile = t.pic && t.pic.file;
  t.pic = { status: 'painting', msg: 'Waiting for the picture engine' };
  renderPic(t);
  try {
    const w = state.world && state.world.id === job.gameId ? worldForNative() : null;
    if (!w) throw new Error('story closed');
    const r = await nativeCall('paint', {
      world: w, tags: t.tags, turn: index, redo: job.redo,
      file: `${job.gameId}_${t.id}_${Date.now().toString(36)}`,
    }, msg => { t.pic.msg = msg; renderPic(t); });
    if (oldFile && NATIVE) NATIVE.deletePic(oldFile);
    t.pic = { status: 'done', file: r.file, model: r.model_name || r.model, seed: r.seed, prompt: r.prompt, seconds: r.seconds, why: r.why };
    if (!state.world.model && r.model) updateWorld(job.gameId, { model: r.model });  // keep one model for this story
  } catch (e) {
    t.pic = { status: 'error', msg: e.message, file: oldFile };
  }
  if (state.game === game) { saveGame(); renderPic(t); } else store.set(gameKey(job.gameId), game);
  painting = false;
  pumpPaint();
}

function renderGame() {
  const g = state.game, w = state.world;
  $('game-title').textContent = `${w.title} · turn ${g.turns.length}`;
  const box = $('story-history');
  box.innerHTML = '';
  g.turns.forEach(t => {
    const e = document.createElement('div');
    e.className = 'story-entry'; e.id = 'turn-' + t.id;
    let html = t.action ? `<div class="action">${esc(t.action)}</div>` : '';
    html += `<div class="pic-slot"></div>`;
    if (t.status === 'writing') html += `<div class="writing"><div class="spinner"></div>The storyteller is writing…</div>`;
    else if (t.status === 'error') html += `<p class="error">The storyteller had a problem: ${esc(t.error)}. Tap “↻ Again”.</p>`;
    else html += `<div class="narrative">${paras(t.narrative)}</div>`;
    e.innerHTML = html;
    box.appendChild(e);
    renderPic(t);
  });
  box.scrollTop = box.scrollHeight;

  const last = g.turns[g.turns.length - 1];
  const sug = $('suggested-actions');
  sug.innerHTML = '';
  if (last && last.status === 'done' && last.choices) {
    last.choices.forEach(s => {
      const b = document.createElement('button');
      b.textContent = '→ ' + s;
      b.onclick = () => { $('action-input').value = s; $('action-input').focus(); };
      sug.appendChild(b);
    });
  }
  $('storyteller-input-wrapper').classList.toggle('hidden', !state.storyteller);
  updateButtons();
}

function renderPic(t) {
  const slot = document.querySelector('#turn-' + t.id + ' .pic-slot');
  if (!slot) return;
  const p = t.pic;
  if (!p) { slot.innerHTML = ''; return; }
  const shape = state.world.shape || 'wide';
  if (p.status === 'done' && p.file) {
    slot.innerHTML = `<div class="pic ${shape}"><img src="/pic/${encodeURIComponent(p.file)}" alt="Scene"></div>`;
    slot.querySelector('img').onclick = () => openViewer(t);
  } else if (p.status === 'error') {
    const img = p.file ? `<img src="/pic/${encodeURIComponent(p.file)}" alt="">` : '';
    slot.innerHTML = `<div class="pic ${shape}">${img}<div class="pic-wait"><span class="error">Picture failed: ${esc(p.msg)}</span><button class="plain-btn">Try again</button></div></div>`;
    slot.querySelector('button').onclick = () => queuePaint(state.game.turns.indexOf(t), true);
  } else {
    slot.innerHTML = `<div class="pic ${shape}"><div class="pic-wait"><div class="spinner"></div><span>${esc(p.status === 'queued' ? 'Picture waiting in line' : (p.msg || 'Painting'))}</span></div></div>`;
  }
}

function updateButtons() {
  const g = state.game;
  $('take-action-btn').disabled = state.busy;
  $('take-action-btn').textContent = state.busy ? 'Writing…' : 'Go →';
  $('prev-turn-btn').disabled = state.busy || !g || g.turns.length < 2;
  $('regen-btn').disabled = state.busy || !g || g.turns.length < 1;
}

function openViewer(t) {
  const p = t.pic;
  $('viewer-img').src = '/pic/' + encodeURIComponent(p.file);
  $('viewer-info').textContent = `${p.model || ''} · seed ${p.seed || ''} · ${p.seconds || '?'} s`;
  $('viewer-save').onclick = () => toast(NATIVE && NATIVE.saveToGallery(p.file) ? 'Saved to Gallery (Easel/Stories)' : 'Could not save');
  $('viewer-redo').onclick = () => { $('viewer').classList.add('hidden'); queuePaint(state.game.turns.indexOf(t), true); };
  $('viewer').classList.remove('hidden');
}

function removeLastTurn() {
  const t = state.game.turns.pop();
  if (t && t.pic && t.pic.file && NATIVE) NATIVE.deletePic(t.pic.file);
  return t;
}

// ------------------------------------------------------------------ menu

function renderMenu() {
  const w = state.world;
  $('storyteller-status').textContent = state.storyteller ? 'On' : 'Off';
  $('style-name').textContent = (STYLES.find(s => s[0] === w.style) || STYLES[0])[1];
  $('fast-status').textContent = w.fast !== false ? 'On' : 'Off';
  $('pics-status').textContent = w.pictures !== false ? 'On' : 'Off';
  const s = engineStatus();
  $('engine-note').textContent = `Story AI: ${s.smart ? 'smart (3B)' : s.fast ? 'fast (1.5B)' : 'not installed'}. ` +
    `Picture model: ${w.model ? w.model : 'Easel picks one on the first picture'}.` + (s.lcm ? '' : ' Fast pictures need the lcm_lora LoRA in Easel.');
}

async function menuAction(a) {
  const w = state.world;
  if (a === 'storyteller') { state.storyteller = !state.storyteller; store.set('es-storyteller', state.storyteller); renderGame(); }
  if (a === 'style') {
    const v = await dialog('Pick the art style. New pictures use it; old ones stay.', STYLES.map(([k, l]) => [l, k, k === w.style ? 'gold-btn' : 'plain-btn']).concat([['Cancel', null]]));
    if (v) updateWorld(w.id, { style: v, model: '' });
  }
  if (a === 'fast') updateWorld(w.id, { fast: w.fast === false });
  if (a === 'pictures') updateWorld(w.id, { pictures: w.pictures === false });
  if (a === 'copy') {
    const text = state.game.turns.map(t => (t.action ? `> ${t.action}\n\n` : '') + (t.narrative || '')).join('\n\n');
    copyText(`${w.title}\n\n${text}`);
  }
  if (a === 'restart') {
    if (await confirmBox('Restart this story? The current one is deleted.', 'Restart')) { deleteGame(w.id); startGame(w); }
    return;
  }
  if (a === 'new') { showScreen('world-browser'); }
  if (a === 'easel') { NATIVE && NATIVE.openEasel(); }
  if (state.game && $('game-screen').classList.contains('active')) renderMenu();
}

function copyText(text) {
  const done = () => toast('Story copied');
  if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(done, () => fallback());
  else fallback();
  function fallback() {
    const ta = document.createElement('textarea'); ta.value = text; document.body.appendChild(ta);
    ta.select(); try { document.execCommand('copy'); done(); } catch (e) { toast('Could not copy'); }
    ta.remove();
  }
}

// ------------------------------------------------------------------ wiring

document.addEventListener('DOMContentLoaded', () => {
  loadData();
  renderStatus();

  $('play-now-btn').onclick = () => showScreen('world-browser');
  document.querySelectorAll('.back-btn').forEach(b => { b.onclick = () => showScreen(b.dataset.target); });
  document.querySelectorAll('.tab').forEach(tab => {
    tab.onclick = () => {
      document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
      tab.classList.add('active'); state.tab = tab.dataset.tab; renderWorldList();
    };
  });
  $('create-world-btn').onclick = () => openCreate(null);
  $('save-world-btn').onclick = saveCreate;
  document.querySelectorAll('[data-close]').forEach(b => { b.onclick = () => $(b.dataset.close).classList.add('hidden'); });
  $('viewer-close').onclick = () => $('viewer').classList.add('hidden');

  $('take-action-btn').onclick = () => {
    const action = $('action-input').value.trim();
    if (!action || state.busy) return;
    const note = state.storyteller ? $('storyteller-input').value.trim() : '';
    $('action-input').value = ''; $('storyteller-input').value = '';
    runTurn({ action, note });
  };
  $('action-input').addEventListener('keydown', e => {
    if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); $('take-action-btn').click(); }
  });
  $('prev-turn-btn').onclick = () => {
    if (state.busy || state.game.turns.length < 2) return;
    const t = removeLastTurn();
    if (t && t.action) $('action-input').value = t.action;
    saveGame(); renderGame();
  };
  $('regen-btn').onclick = () => {
    if (state.busy || state.game.turns.length < 1) return;
    const t = removeLastTurn();
    saveGame();
    if (!t || !t.action) runTurn({ opening: true });
    else runTurn({ action: t.action, note: t.note || '' });
  };

  $('menu-btn').onclick = () => { renderMenu(); $('game-menu').classList.remove('hidden'); };
  document.querySelectorAll('#game-menu button[data-action]').forEach(b => {
    b.onclick = () => {
      const a = b.dataset.action;
      if (['copy', 'restart', 'new', 'easel', 'style'].includes(a)) $('game-menu').classList.add('hidden');
      menuAction(a);
    };
  });
});
