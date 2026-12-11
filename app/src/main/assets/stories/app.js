// Easel Stories 1.29: interactive stories written by the on-phone storyteller; Easel paints the pictures.
// Has every Infinite Worlds feature (results, place and time, secret info, tracked items, events, summary,
// character sheet, skills, World Toolkit, image subject + looks memory, picture options, saves, PDF, sharing)
// in a chat-app layout. The player never writes a picture prompt.
'use strict';

const NATIVE = window.EaselStories || null;

const STYLES = [['realistic', 'Photorealistic'], ['cinematic', 'Hollywood movie'], ['beautiful', 'Everyone is beautiful'], ['dramatic', 'Dramatic photo'],
  ['candid', 'Candid photo'], ['cgi', 'Realistic CGI'], ['3d', '3D render'], ['anime', 'Anime'], ['comic', 'Comic book'], ['pulp', 'Pulp fantasy'],
  ['dark', 'Dark fantasy'], ['colorful', 'Colorful fantasy'], ['cyberpunk', 'Cyberpunk'], ['pixel', 'Retro video game'], ['noir', 'Noir drawing'],
  ['drawn', 'Pencil drawing'], ['digital', 'Digital illustration'], ['vector', 'Vector art'], ['retro', 'Retro illustration'], ['concept', 'Concept art'],
  ['popart', 'Pop art poster'], ['painted', 'Painted'], ['watercolor', 'Watercolor'], ['storybook', 'Storybook'], ['lego', 'Lego'], ['voxel', 'Minecraft'],
  ['custom', 'Custom (your words)']];
const SHAPES = [['wide', 'Wide'], ['square', 'Square'], ['tall', 'Tall']];
const ILLUSTRATE = [['every', 'Every turn'], ['new', 'New things only'], ['off', 'Off']];
const RESULT_TEXT = { SUCCESS: '✓ Success', FAILURE: '✗ Failed', DENIED: '⊘ Not possible' };

const EXAMPLES = [
  {
    id: 'ex1', title: 'Seabreeze Café', emoji: '☕',
    description: 'You inherit a small café in a quiet coastal town. Help the locals, uncover secrets, and decide the café’s fate.',
    premise: 'A cozy coastal café mystery in a small seaside town. The player is the new owner of the Seabreeze Café. Some regulars act strangely, and the previous owner vanished a year ago.',
    background: 'Your aunt Rose ran the café for thirty years, then disappeared one stormy night. Her will left the café to you.',
    objective: 'Restore the café and find out what happened to Aunt Rose.',
    hero: 'Alex', look: 'young woman, short brown hair, green apron over a cream sweater',
    skills: 'Baking = 7\nCharm = 6\nSleuthing = 4', track: 'Money = 120\nReputation = 3\nClues = none',
    characters: 'Dylan = young man, messy blond hair, overalls, tool belt; the handyman\nMrs. Jenkins = old woman, white bun, round glasses, knitted shawl; Rose’s best friend',
    events: 'When the hero opens the locked storeroom -> they find Rose’s diary with a missing page\nWhen Reputation reaches 6 -> a food critic visits the café',
    writing: 'Warm, cozy, a little funny', style: 'storybook',
  },
  {
    id: 'ex2', title: 'Last Train Home', emoji: '🚂',
    description: 'You conduct the last train of the night. A station appears where the tracks should end.',
    premise: 'Night-time mystery on a late passenger train. The player is the conductor. A station appears that should not exist. Passengers have secrets.',
    background: 'The 11:40 local has run the same route for forty years. Tonight the timetable has one stop too many.',
    objective: 'Get every passenger home safely, or learn the truth about the extra station.',
    hero: 'Walt', look: 'middle-aged man, grey beard, navy conductor uniform and cap',
    skills: 'Calm = 7\nObservation = 6\nStrength = 3', track: 'Passengers = 6\nTime = 23:40',
    characters: 'June = young woman, black bob haircut, yellow raincoat; a nervous student\nMr. Hale = old man, bowler hat, grey suit, silver cane; knows too much',
    events: 'When the train stops at the extra station -> one passenger is gone and their seat is cold',
    writing: 'Quiet, eerie, short sentences', style: 'painted',
  },
  {
    id: 'ex3', title: 'Dragon’s Toll', emoji: '🐉',
    description: 'A dragon guards the only bridge. Its toll: one happy memory. Pay or take the long way?',
    premise: 'High fantasy. The player is a traveler. An ancient dragon guards the only bridge over a deep gorge and demands one happy memory as toll. Other paths exist but are dangerous.',
    background: 'Your village is sick and the only healer lives across the gorge.',
    objective: 'Reach the healer on the far side of the gorge.',
    hero: 'Rowan', look: 'young man, dark hair, worn brown cloak, leather satchel',
    skills: 'Sword = 4\nWits = 6\nClimbing = 5', track: 'Health = 10\nMemories given = 0\nInventory = bread, rope, a wooden flute',
    characters: 'Vaeltharion = huge ancient dragon, bronze scales, one clouded eye',
    events: 'When the hero gives a memory -> they forget something important later in the story',
    writing: 'Epic but warm, like a fairy tale', style: 'painted',
  },
  {
    id: 'ex4', title: 'Powerthief', emoji: '⚡',
    description: 'You can steal one power from anyone you touch — but each theft has a cost.',
    premise: 'Urban fantasy in a modern city where some people have powers. The player can steal an ability for one hour by touching someone. Each theft has a cost.',
    background: 'A power agency has started hunting people like you.',
    objective: 'Stay free and find out who is behind the agency.',
    hero: 'Kai', look: 'young man, black hair, grey hoodie, dark jeans',
    skills: 'Stealth = 6\nFighting = 4\nTech = 5', track: 'Health = 10\nStolen power = none\nHeat = 1',
    characters: 'Agent Vos = tall woman, silver buzz cut, black long coat, mirrored glasses; the hunter',
    events: 'When Heat reaches 5 -> the agency raids the hero’s hideout',
    writing: 'Fast, punchy, comic book', style: 'comic',
  },
];

// ------------------------------------------------------------------ storage

const store = {
  get(k, d) { try { const v = localStorage.getItem(k); return v ? JSON.parse(v) : d; } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); return true; } catch (e) { toast('Phone storage for stories is full: delete an old story'); return false; } },
  del(k) { try { localStorage.removeItem(k); } catch (e) {} },
};

const state = {
  worlds: store.get('es2-worlds', []),
  edits: store.get('es2-edits', {}),
  gameIds: store.get('es2-games', []),
  prefs: Object.assign({ storyteller: false, llm: 'best' }, store.get('es2-prefs', {})),
  game: null, world: null,
  tab: 'stories', seg: 'all',
  busy: false, busyText: '',
  editing: null,
  summaryJob: null,
};

const saveWorlds = () => { store.set('es2-worlds', state.worlds); store.set('es2-edits', state.edits); };
const savePrefs = () => store.set('es2-prefs', state.prefs);
const gameKey = id => 'es2-g-' + id;
const loadGame = id => store.get(gameKey(id), null);
function saveGame(g = state.game) {
  if (!g) return;
  g.updated = Date.now();
  store.set(gameKey(g.id), g);
  if (!state.gameIds.includes(g.id)) { state.gameIds.unshift(g.id); store.set('es2-games', state.gameIds); }
}
function deleteGameData(id) {
  store.del(gameKey(id));
  state.gameIds = state.gameIds.filter(x => x !== id);
  store.set('es2-games', state.gameIds);
}
const allGames = () => state.gameIds.map(loadGame).filter(Boolean).sort((a, b) => (b.updated || 0) - (a.updated || 0));

function defaults(w) {
  return Object.assign({
    premise: '', background: '', objective: '', hero: 'you', look: '', skills: '', track: '', characters: '', events: '',
    writing: '', rules: '', style: 'painted', extra: '', negative: '', firstAction: '', victory: '', victoryText: '', defeat: '', defeatText: '', coverTags: '', shape: 'wide', illustrate: 'every', imageModel: '', fast: true, face: true,
    seed: 4242, model: '', cover: '', emoji: '📖',
  }, w);
}
const allWorlds = () => [...EXAMPLES.map(w => defaults(Object.assign({}, w, state.edits[w.id] || {}))), ...state.worlds.map(defaults)];
const findWorld = id => allWorlds().find(w => w.id === id);
const isExample = id => id.startsWith('ex');
function updateWorld(id, change) {
  const own = state.worlds.find(w => w.id === id);
  if (own) Object.assign(own, change); else state.edits[id] = Object.assign(state.edits[id] || {}, change);
  saveWorlds();
  if (state.world && state.world.id === id) state.world = findWorld(id);
}

// ------------------------------------------------------------------ small helpers

const $ = id => document.getElementById(id);
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const paras = s => String(s || '').split(/\n+/).map(p => p.trim()).filter(Boolean).map(p => `<p>${esc(p)}</p>`).join('');
const uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 6);
const clone = o => JSON.parse(JSON.stringify(o));
const picUrl = f => '/pic/' + encodeURIComponent(f);
let toastTimer;
function toast(msg) { const t = $('toast'); t.textContent = msg; t.classList.remove('hidden'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.add('hidden'), 2800); }
function ago(t) {
  const s = (Date.now() - (t || 0)) / 1000;
  if (s < 60) return 'now'; if (s < 3600) return Math.floor(s / 60) + 'm'; if (s < 86400) return Math.floor(s / 3600) + 'h';
  return new Date(t).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
}
function parseKV(text) {
  const o = {};
  String(text || '').split('\n').forEach(l => {
    const i = l.search(/[=:]/); if (i < 1) return;
    const k = l.slice(0, i).trim(), v = l.slice(i + 1).trim();
    if (k && v) o[k] = v;
  });
  return o;
}
function parseCast(text) {
  const o = {};
  String(text || '').split('\n').forEach(l => {
    const i = l.indexOf('='); if (i < 1) return;
    const k = l.slice(0, i).trim(); let v = l.slice(i + 1).trim();
    v = v.split(';')[0].trim();                 // looks only; the role after ';' is for the story
    if (k && v) o[k] = v;
  });
  return o;
}
const parseEvents = text => String(text || '').split('\n').map(s => s.trim()).filter(Boolean).map((t, i) => ({ n: i + 1, text: t }));

function dialog(text, buttons, input) {
  return new Promise(resolve => {
    $('dialog-text').textContent = text;
    const inp = $('dialog-input');
    inp.classList.toggle('hidden', input == null);
    if (input != null) inp.value = input;
    const box = $('dialog-buttons'); box.innerHTML = '';
    buttons.forEach(([label, value, cls]) => {
      const b = document.createElement('button');
      b.className = cls || 'ghost-btn'; b.textContent = label;
      b.onclick = () => { $('dialog').classList.add('hidden'); resolve(input != null && value === true ? inp.value : value); };
      box.appendChild(b);
    });
    $('dialog').classList.remove('hidden');
    if (input != null) setTimeout(() => inp.focus(), 50);
  });
}
const confirmBox = (text, yes = 'Yes') => dialog(text, [['Cancel', false], [yes, true, 'pill-btn']]);
const askText = (text, value) => dialog(text, [['Cancel', null], ['OK', true, 'pill-btn']], value || '');

function actionSheet(title, items) {
  $('as-title').textContent = title || '';
  const box = $('as-items'); box.innerHTML = '';
  items.filter(Boolean).forEach(it => {
    const b = document.createElement('button');
    if (it.danger) b.className = 'danger';
    b.innerHTML = `<span class="ic">${it.icon || ''}</span><span>${esc(it.label)}</span>${it.opt ? `<span class="opt">${esc(it.opt)}</span>` : ''}`;
    b.onclick = () => { if (!it.keep) $('action-sheet').classList.add('hidden'); it.run(); };
    box.appendChild(b);
  });
  $('action-sheet').classList.remove('hidden');
}

// ------------------------------------------------------------------ native bridge

let jobN = 0;
const jobs = {};
function nativeCall(kind, payload, onProgress) {
  return new Promise((resolve, reject) => {
    const id = 'j' + (++jobN) + '_' + Date.now();
    jobs[id] = { resolve, reject, onProgress };
    if (!NATIVE) { mock(kind, id, payload); return; }
    if (kind === 'installLlm') NATIVE.installLlm(id, !!payload.smart);
    else if (kind === 'installBigLlm') NATIVE.installBigLlm(id);
    else if (kind === 'importWorld') NATIVE.importWorld(id);
    else NATIVE[kind](id, JSON.stringify(payload));
  });
}
window.easelProgress = (id, msg) => { const j = jobs[id]; if (j && j.onProgress) j.onProgress(msg); };
window.easelDone = (id, status, json) => {
  const j = jobs[id]; if (!j) return;
  delete jobs[id];
  let data = {}; try { data = JSON.parse(json); } catch (e) {}
  status === 'ok' ? j.resolve(data) : j.reject(new Error(data.error || 'Something went wrong'));
};
let statusCache = null;
function currentLlm() {
  const s = engineStatus(), p = state.prefs.llm;
  if (p === 'big' && s.big || (p === 'best' && s.big)) return 'big';
  if (p === 'smart' && s.smart) return 'smart';
  if (p === 'fast' && s.fast) return 'fast';
  return s.smart ? 'smart' : s.fast ? 'fast' : s.big ? 'big' : 'none';
}
const LLM_NAME = { big: 'Big (7B)', smart: 'Smart (3B)', fast: 'Fast (1.5B)', none: 'none' };
function engineStatus(fresh) {
  if (statusCache && !fresh) return statusCache;
  if (!NATIVE) statusCache = { default_styles: { realistic: { words: 'photo, realistic', neg: 'drawing' }, painted: { words: 'digital painting', neg: 'photo' } }, default_framing: { solo: 'full body shot', group: 'full body, wide shot', scene: 'wide shot' }, default_skip_lora_words: 'lcm, face, skin', default_system: 'You are the storyteller...', default_opening: 'Start the story now...', adults_rule: 'Every character is an adult...', default_negative: 'text, words, blurry, lowres', default_quality: 'detailed background, highly detailed', safety_negative: 'child, kid, minor, teen, loli, young girl', free_gb: 21.4, lora_names: ['add_detail', 'ghibli_style', 'good_hands'], llm: true, fast: true, smart: false, big: false, models: 2, model_names: ['DreamShaper8_pruned', 'revAnimated_V2_Rebirth_fp16'], lcm: true };
  else { try { statusCache = JSON.parse(NATIVE.status()); } catch (e) { statusCache = { llm: false, models: 0, model_names: [] }; } }
  return statusCache;
}

// Browser preview only: fake answers so the page can be tried on a computer.
function mock(kind, id, p) {
  const done = o => easelDone(id, 'ok', JSON.stringify(o));
  setTimeout(() => {
    if (kind === 'turn') {
      const n = (p.history || []).length;
      done({
        narrative: p.opening ? `Rain taps the windows of ${p.world.title}. You stand in the doorway, keys in hand.\n\nBehind the counter, Dylan looks up and smiles too quickly.`
          : `You ${String(p.action).toLowerCase()}. It goes better than you hoped, but not the way you planned.\n\nSomewhere upstairs, a floorboard creaks.`,
        choices: ['Ask Dylan what he is hiding', 'Check the storeroom', 'Make a pot of coffee'],
        result: n % 3 === 2 ? 'FAILURE' : 'SUCCESS', place: n ? 'The café kitchen, evening' : 'The café, a rainy morning',
        secret: 'Dylan has the storeroom key in his pocket.', focus: n % 2 ? 'Dylan' : 'scene',
        picture: 'cozy seaside cafe interior, Dylan behind the counter, rain on windows, warm lamp light',
        new_cast: n === 0 ? { Dylan: 'young man, messy blond hair, overalls' } : {}, changed: {},
        track: n ? { Money: String(120 - n * 5) } : {}, events: n === 3 ? [1] : [],
      });
    } else if (kind === 'paint') {
      const steps = ['Starting the picture engine', 'Loading revAnimated', 'Painting 1/8', 'Painting 3/8', 'Painting 5/8', 'Painting 8/8', 'Fixing a face', 'Face 4/8'];
      steps.forEach((m, i) => setTimeout(() => easelProgress(id, m), 150 * i));
      setTimeout(() => done({ file: 'mock.jpg', model_name: 'Mock', seed: 1, seconds: 2, prompt: 'mock' }), 150 * steps.length + 100);
    } else if (kind === 'summarize') done({ summary: 'You took over the café and met Dylan.' });
    else if (kind === 'worldGen') done({ premise: p.idea + ' (expanded)', background: 'Long ago...', hero: 'Mara', look: 'old woman, grey braid', objective: 'Find the truth', skills: 'Wits = 6\nStrength = 3', track: 'Health = 10\nOil = 5', characters: 'Edda = young woman, red hair; assistant', events: 'When the lamp goes out -> a ship crashes', writing: 'Moody', style: 'dark' });
    else if (kind === 'tags') done({ tags: 'a lighthouse on a rocky island, storm, night' });
    else if (kind === 'importWorld') easelDone(id, 'error', JSON.stringify({ error: 'Only on the phone' }));
    else done({});
  }, 600);
}

// ------------------------------------------------------------------ navigation

function show(id) {
  document.querySelectorAll('.screen').forEach(s => s.classList.remove('active'));
  $(id).classList.add('active');
}
function goHome(tab) {
  if (tab) state.tab = tab;
  show('screen-home');
  document.querySelectorAll('.nav-btn').forEach(b => b.classList.toggle('active', b.dataset.tab === state.tab));
  $('tab-stories').classList.toggle('active', state.tab === 'stories');
  $('tab-worlds').classList.toggle('active', state.tab === 'worlds');
  $('import-btn').classList.toggle('hidden', state.tab !== 'worlds');
  renderStatus();
  state.tab === 'stories' ? renderStories() : renderWorlds();
}
window.easelBack = () => {
  if ($('screen-settings').classList.contains('active') && $('dialog').classList.contains('hidden') && $('action-sheet').classList.contains('hidden')) { goHome(); return true; }
  for (const m of ['viewer', 'dialog', 'action-sheet', 'world-sheet']) {
    if (!$(m).classList.contains('hidden')) { $(m).classList.add('hidden'); return true; }
  }
  if ($('sheet').classList.contains('open')) { closeSheet(); return true; }
  if ($('screen-editor').classList.contains('active')) { goHome(); return true; }
  if ($('screen-chat').classList.contains('active')) { goHome('stories'); return true; }
  if (state.tab !== 'stories') { goHome('stories'); return true; }
  return false;
};

// ------------------------------------------------------------------ home: status, stories, worlds

async function getBigLlm() {
  const s = engineStatus(true);
  if (s.big) { toast('The big story AI is already installed'); return; }
  if (!await confirmBox('Download the big story AI (Qwen 2.5 7B, about 5.1 GB)?\n\nIt writes much better stories. Each turn takes about 1–3 minutes. Use Wi-Fi.', 'Download')) return;
  const job = { key: 'llm:big', label: 'Big story AI download', msg: 'Starting', pct: 0, state: 'painting', icon: '⤓' };
  painting.jobs.push(job); renderPainting();
  try {
    await nativeCall('installBigLlm', {}, m => { const n = /(\d+)%/.exec(m); job.msg = 'Downloading'; job.pct = n ? +n[1] : job.pct; renderPainting(); });
    state.prefs.llm = 'big'; savePrefs(); engineStatus(true);
    toast('Big story AI installed and selected');
  } catch (e) { toast('Download failed: ' + e.message); }
  painting.jobs = painting.jobs.filter(j => j !== job); renderPainting(); renderStatus();
}

function renderStatus() {
  const s = engineStatus(true);
  const box = $('status-box');
  const parts = [];
  if (!s.llm) parts.push(`<b>Get the story AI first.</b> It writes the story and tells Easel what to paint.
    <div class="row"><button class="pill-btn" id="dl-big">Big one (5.1 GB, best)</button><button class="soft-btn" id="dl-smart">Smart (2.4 GB)</button><button class="soft-btn" id="dl-fast">Fast (875 MB)</button></div>`);
  if (s.models === 0) parts.push(`<b>No picture models.</b> Install one in Easel first.<div class="row"><button class="soft-btn" id="open-easel">Open Easel</button></div>`);
  box.innerHTML = parts.join('<hr style="border:none;border-top:1px solid #efd7a8;margin:10px 0">');
  box.classList.toggle('hidden', !parts.length);
  const dl = smart => async () => {
    box.innerHTML = '<div style="display:flex;gap:10px;align-items:center"><div class="spinner"></div><span id="dl-msg">Starting the download…</span></div>';
    try { await nativeCall('installLlm', { smart }, m => { const e = $('dl-msg'); if (e) e.textContent = m; }); toast('Story AI installed'); }
    catch (e) { toast('Download failed: ' + e.message); }
    renderStatus();
  };
  if ($('dl-fast')) $('dl-fast').onclick = dl(false);
  if ($('dl-smart')) $('dl-smart').onclick = dl(true);
  if ($('dl-big')) $('dl-big').onclick = getBigLlm;
  if ($('open-easel')) $('open-easel').onclick = () => NATIVE && NATIVE.openEasel();
}

function lastPic(g) {
  for (let i = g.turns.length - 1; i >= 0; i--) { const v = cur(g.turns[i]); if (v && v.pic && v.pic.file) return v.pic.file; }
  return '';
}
function avatarHtml(file, emoji) { return file ? `<img src="${picUrl(file)}" alt="">` : esc(emoji || '📖'); }
function coverOf(w) {
  if (w.cover) return w.cover;
  const g = allGames().find(x => x.worldId === w.id);
  return g ? lastPic(g) : '';
}

function renderStories() {
  const list = $('story-list');
  const games = allGames();
  if (!games.length) {
    list.innerHTML = `<div class="empty"><span class="big">💬</span>No stories yet.<br>Tap <b>+</b> to pick a world and start one.</div>`;
    return;
  }
  list.innerHTML = '';
  games.forEach(g => {
    const w = findWorld(g.worldId);
    if (!w) return;
    const last = [...g.turns].reverse().map(cur).find(v => v && v.narrative);
    const row = document.createElement('div');
    row.className = 'story-row';
    row.innerHTML = `<div class="avatar">${avatarHtml(lastPic(g) || w.cover, w.emoji)}</div>
      <div class="txt"><div class="t1"><span class="name">${esc(g.title || w.title)}</span><span class="time">${ago(g.updated)}</span></div>
      <div class="last">${esc(last ? last.narrative.replace(/\s+/g, ' ') : 'Not started')}</div></div>
      <button class="more">⋯</button>`;
    row.onclick = () => openGame(g.id);
    row.querySelector('.more').onclick = e => { e.stopPropagation(); storyMenu(g); };
    list.appendChild(row);
  });
}

function storyMenu(g) {
  actionSheet(g.title, [
    { icon: '▶', label: 'Open', run: () => openGame(g.id) },
    { icon: '✎', label: 'Rename', run: async () => { const t = await askText('Story name', g.title); if (t) { g.title = t.trim(); saveGame(g); renderStories(); } } },
    { icon: '⧉', label: 'Save a copy', run: () => { copyGame(g); renderStories(); toast('Copy saved'); } },
    { icon: '🗑', label: 'Delete story', danger: true, run: async () => {
      if (await confirmBox(`Delete “${g.title}”? Its pictures are deleted too.`, 'Delete')) { deleteGameData(g.id); gcPics(); renderStories(); }
    } },
  ]);
}

function copyGame(g) {
  const c = clone(g);
  c.id = 'g' + uid(); c.title = g.title + ' (copy)'; c.created = c.updated = Date.now();
  saveGame(c);
  return c;
}

function renderWorlds() {
  document.querySelectorAll('.seg-btn').forEach(b => b.classList.toggle('active', b.dataset.seg === state.seg));
  const grid = $('world-grid');
  let ws = allWorlds();
  if (state.seg === 'examples') ws = ws.filter(w => isExample(w.id));
  if (state.seg === 'yours') ws = ws.filter(w => !isExample(w.id));
  grid.innerHTML = ws.length ? '' : '<div class="empty" style="grid-column:1/3">No worlds of your own yet. Tap <b>+</b> to make one.</div>';
  ws.forEach(w => {
    const t = document.createElement('button');
    t.className = 'world-tile';
    const c = coverOf(w);
    t.innerHTML = `<div class="cover">${c ? `<img src="${picUrl(c)}" alt="">` : esc(w.emoji)}${coverWaitHtml('cover:' + w.id)}</div>
      <div class="wt"><b>${esc(w.title)}</b><span>You play ${esc(w.hero)} · ${(STYLES.find(s => s[0] === w.style) || STYLES[0])[1]}</span></div>`;
    t.onclick = () => openWorldSheet(w.id);
    grid.appendChild(t);
  });
}

function openWorldSheet(id) {
  const w = findWorld(id);
  const c = coverOf(w);
  $('ws-cover').innerHTML = (c ? `<img src="${picUrl(c)}" alt="">` : esc(w.emoji)) + coverWaitHtml('cover:' + id);
  $('ws-title').textContent = w.title;
  $('ws-desc').textContent = w.description || w.premise;
  $('ws-meta').textContent = `You play ${w.hero}${w.objective ? ' · Goal: ' + w.objective : ''}`;
  const games = allGames().filter(g => g.worldId === id);
  const box = $('ws-actions'); box.innerHTML = '';
  const btn = (label, cls, fn) => { const b = document.createElement('button'); b.className = cls; b.textContent = label; b.onclick = () => { $('world-sheet').classList.add('hidden'); fn(); }; box.appendChild(b); };
  btn('Start a new story', 'pill-btn', () => startGame(id));
  if (games.length) btn(`Continue (${games.length})`, 'soft-btn', () => openGame(games[0].id));
  btn(isExample(id) ? 'Edit a copy' : 'Edit', 'ghost-btn', () => openEditor(id));
  btn('🎨 Paint cover', 'ghost-btn', () => paintCover(id));
  btn('Share', 'ghost-btn', () => exportWorld(id));
  if (!isExample(id)) btn('Delete', 'ghost-btn', async () => {
    if (!await confirmBox(`Delete the world “${w.title}” and all its stories?`, 'Delete')) return;
    allGames().filter(g => g.worldId === id).forEach(g => deleteGameData(g.id));
    state.worlds = state.worlds.filter(x => x.id !== id); saveWorlds(); gcPics(); renderWorlds();
  });
  $('world-sheet').classList.remove('hidden');
}

// ------------------------------------------------------------------ world editor + World Toolkit

function chipRow(boxId, items, value) {
  const box = $(boxId); box.innerHTML = ''; box.dataset.value = value;
  items.forEach(([v, label]) => {
    const c = document.createElement('button');
    c.type = 'button'; c.className = 'chip' + (v === value ? ' on' : ''); c.textContent = label;
    c.onclick = () => { box.dataset.value = v; box.querySelectorAll('.chip').forEach(x => x.classList.toggle('on', x === c)); };
    box.appendChild(c);
  });
}
function modelSelect(sel, value) {
  const names = engineStatus().model_names || [];
  const xl = engineStatus().sdxl_models || [];
  sel.innerHTML = `<option value="">Auto (see Settings: Auto picture engine)</option>` + names.map(n => `<option value="${esc(n)}"${n === value ? ' selected' : ''}>${esc(n)}${xl.includes(n) ? ' · SDXL' : ''}</option>`).join('');
}
const FIELDS = ['title', 'premise', 'hero', 'look', 'background', 'objective', 'firstAction', 'skills', 'track', 'characters', 'events', 'victory', 'victoryText', 'defeat', 'defeatText', 'writing', 'rules', 'extra', 'negative'];

function openEditor(id, data) {
  if (!data) state.importedExtra = null;
  let w = id ? findWorld(id) : defaults(Object.assign({ title: '' }, data || {}));
  state.editing = id && !isExample(id) ? id : null;
  $('editor-heading').textContent = state.editing ? 'Edit world' : (id ? 'Copy of ' + w.title : 'New world');
  FIELDS.forEach(f => { $('f-' + f).value = w[f] || ''; });
  if (w.hero === 'you') $('f-hero').value = '';
  if (id && isExample(id)) $('f-title').value = w.title + ' (mine)';
  chipRow('f-style', STYLES, w.style);
  chipRow('f-illustrate', ILLUSTRATE, w.illustrate);
  chipRow('f-shape', SHAPES, w.shape);
  modelSelect($('f-model'), w.imageModel);
  $('f-fast').checked = w.fast !== false;
  $('f-face').checked = w.face !== false;
  $('f-gen-msg').textContent = '';
  show('screen-editor');
  $('screen-editor').querySelector('.editor-body').scrollTop = 0;
}

async function generateWorld() {
  const title = $('f-title').value.trim(), idea = $('f-premise').value.trim();
  if (!idea && !title) { toast('Write a title or a short idea first'); return; }
  if (!engineStatus().llm) { toast('Get the story AI first (home screen)'); return; }
  const b = $('f-generate'); b.disabled = true; $('f-gen-msg').textContent = 'The story AI is building your world (about a minute)…';
  try {
    const r = await nativeCall('worldGen', { title, idea, llm: state.prefs.llm });
    const put = (f, v) => { if (v && !$('f-' + f).value.trim()) $('f-' + f).value = v; };
    if (r.premise && r.premise.length > idea.length) $('f-premise').value = r.premise;
    ['background', 'objective', 'skills', 'track', 'characters', 'events', 'writing'].forEach(f => put(f, r[f]));
    put('hero', r.hero); put('look', r.look);
    if (r.style) chipRow('f-style', STYLES, r.style);
    $('f-gen-msg').textContent = 'Done. Change anything you like, then Save.';
  } catch (e) { $('f-gen-msg').textContent = 'It did not work: ' + e.message; }
  b.disabled = false;
}

function saveEditor() {
  const d = {};
  FIELDS.forEach(f => { d[f] = $('f-' + f).value.trim(); });
  if (!d.premise) { toast('Write the setting and story first'); return; }
  d.title = d.title || 'Untitled world';
  d.hero = d.hero || 'you';
  d.description = (state.importedDesc || d.premise).slice(0, 150) + ((state.importedDesc || d.premise).length > 150 ? '…' : '');
  state.importedDesc = '';
  if (!state.editing && state.importedExtra) Object.assign(d, state.importedExtra);
  state.importedExtra = null;
  d.style = $('f-style').dataset.value; d.illustrate = $('f-illustrate').dataset.value; d.shape = $('f-shape').dataset.value;
  d.imageModel = $('f-model').value; d.fast = $('f-fast').checked; d.face = $('f-face').checked;
  if (d.style === 'custom' && !d.extra) { toast('Custom style: write your style words first'); return; }
  if (state.editing) {
    const old = state.worlds.find(x => x.id === state.editing);
    if (old.style !== d.style || old.imageModel !== d.imageModel) d.model = '';
    Object.assign(old, d);
  } else {
    state.worlds.push(Object.assign({ id: 'w' + uid(), seed: Math.floor(Math.random() * 2e9), model: '', emoji: '📖' }, d));
  }
  saveWorlds();
  state.seg = 'yours';
  goHome('worlds');
  toast('World saved');
}

// ------------------------------------------------------------------ share / import worlds

const SHARE_FIELDS = ['title', 'description', 'premise', 'background', 'objective', 'hero', 'look', 'skills', 'track', 'characters', 'events', 'writing', 'rules', 'style', 'extra', 'negative', 'shape', 'illustrate', 'emoji', 'firstAction', 'victory', 'victoryText', 'defeat', 'defeatText', 'coverTags'];
function exportWorld(id) {
  const w = findWorld(id);
  const o = { easelStoriesWorld: 1 };
  SHARE_FIELDS.forEach(f => { o[f] = w[f]; });
  const json = JSON.stringify(o, null, 1);
  if (!NATIVE) { toast('Sharing only works on the phone'); return; }
  const where = NATIVE.exportWorld(w.title, json);
  if (where) toast('Saved to ' + where);
}
const IW_STEPS = 'To copy a world from Infinite Worlds:\n\n1. On infiniteworlds.app, open Menu → World Browser.\n2. Find the world and tap Edit (for a shared world, play it once first so it is in Your Worlds).\n3. Tick "Show optional features" at the bottom.\n4. Open "Misc advanced features" and tick "Show raw JSON".\n5. Select all the text in that box and copy it.\n6. Tap "Discard changes" so nothing changes there.\n7. Come back here and paste it.';
function importMenu() {
  actionSheet('Add a world', [
    { icon: '🌌', label: 'Paste from Infinite Worlds', run: pasteWorld },
    { icon: '📋', label: 'Paste any world text', run: pasteWorld },
    { icon: '📁', label: 'From a file (shared Easel Stories world)', run: importFromFile },
    { icon: '❔', label: 'How to copy a world from Infinite Worlds', run: () => dialog(IW_STEPS, [['OK', true, 'pill-btn']]) },
  ]);
}
async function pasteWorld() {
  const t = await askText('Paste the world here: the raw JSON from Infinite Worlds, or any world description. (Tap ❔ in the menu for the steps.)', '');
  if (t && t.trim()) importText(t);
}
async function importFromFile() {
  try { const r = await nativeCall('importWorld', {}); await importText(r.text); }
  catch (e) { if (e.message !== 'No file picked') toast('Import failed: ' + e.message); }
}

async function importText(text) {
  if (/infiniteworlds\.app\/(shared\/|#)/i.test(text) && !/[{]/.test(text)) {
    await dialog('That is a link. The world inside it only opens on Infinite Worlds when you are signed in, so Easel cannot read it from here.\n\n' + IW_STEPS, [['OK', true, 'pill-btn']]);
    return;
  }
  let o = null;
  try { const i = text.indexOf('{'), j = text.indexOf('['); o = JSON.parse(text.slice(Math.min(...[i, j].filter(x => x >= 0)))); } catch (e) { o = null; }
  if (o && o.easelStoriesWorld) {          // our own format: add it straight away
    const w = { id: 'w' + uid(), seed: Math.floor(Math.random() * 2e9), model: '' };
    SHARE_FIELDS.forEach(f => { if (o[f] != null) w[f] = String(o[f]); });
    state.worlds.push(w); saveWorlds(); state.seg = 'yours'; goHome('worlds'); toast('World added: ' + w.title);
    return;
  }
  let d = o ? mapForeignWorld(o) : {};
  const found = Object.values(d).filter(v => v && String(v).trim()).length;
  if (!d.premise || found < 3) {
    // not enough known fields: let the story AI read it
    if (!engineStatus().llm) { if (!d.premise) { toast('Could not read that world. Get the story AI first, then try again.'); return; } }
    else {
      toast('The story AI is reading the world (about a minute)…');
      try {
        const plain = o ? flatText(o).slice(0, 4000) : text.slice(0, 4000);
        const r = await nativeCall('worldGen', { title: d.title || '', idea: plain, llm: state.prefs.llm });
        for (const [k, v] of Object.entries(r)) if (v && !d[k]) d[k] = v;
      } catch (e) { if (!d.premise) { toast('Import failed: ' + e.message); return; } }
    }
  }
  if (!d.title) d.title = 'Imported world';
  state.importedDesc = d.description || '';
  state.importedExtra = { coverTags: d.coverTags || '' };
  openEditor(null, d);
  $('editor-heading').textContent = 'Check the imported world';
  toast('Check the fields, then tap Save');
}

// ---- reading other apps' world files (Infinite Worlds and similar). Field names vary, so match loosely.
const norm = k => String(k).toLowerCase().replace(/[^a-z0-9]/g, '');
function flatText(o, out = []) {
  if (o == null) return out.join('\n');
  if (typeof o === 'string') { if (o.trim()) out.push(o.trim()); }
  else if (Array.isArray(o)) o.forEach(x => flatText(x, out));
  else if (typeof o === 'object') for (const [k, v] of Object.entries(o)) {
    if (typeof v === 'string' && v.trim() && !/^(https?:|data:)/.test(v)) out.push(`${k}: ${v.trim()}`);
    else if (typeof v === 'object') flatText(v, out);
  }
  return out.join('\n');
}
// all (key, value) pairs anywhere in the file, nearest to the top first
function walk(o, depth = 0, path = '', out = []) {
  if (o && typeof o === 'object' && depth < 6) {
    for (const [k, v] of Object.entries(o)) {
      out.push({ k: norm(k), v, depth, path: path + '/' + norm(k) });
      if (v && typeof v === 'object') walk(v, depth + 1, path + '/' + norm(k), out);
    }
  }
  return out;
}
function pickStr(pairs, names, avoidPath) {
  const ns = names.map(norm);
  const hits = pairs.filter(p => ns.includes(p.k) && typeof p.v === 'string' && p.v.trim() && !(avoidPath && avoidPath.test(p.path)));
  hits.sort((a, b) => a.depth - b.depth || ns.indexOf(a.k) - ns.indexOf(b.k));
  return hits.length ? hits[0].v.trim() : '';
}
function pickArr(pairs, names) {
  const ns = names.map(norm);
  const h = pairs.filter(p => ns.includes(p.k) && p.v && typeof p.v === 'object').sort((a, b) => a.depth - b.depth)[0];
  if (!h) return [];
  return Array.isArray(h.v) ? h.v : Object.entries(h.v).map(([k, v]) => (v && typeof v === 'object' ? Object.assign({ name: k }, v) : { name: k, value: v }));
}
const field = (x, names) => {
  if (x == null || typeof x !== 'object') return '';
  for (const n of names) for (const [k, v] of Object.entries(x)) if (norm(k) === norm(n) && v != null && typeof v !== 'object' && String(v).trim()) return String(v).trim();
  return '';
};
// Infinite Worlds world JSON (schemaVersion 2.x), read field by field.
const NO_REAL_FACES = t => String(t || '').replace(/[^.,]*\b(face|looks?|likeness) (of|like)\s+[A-Z][\w.'-]+(\s+[A-Z][\w.'-]+)*[^.,]*[.,]?/g, '').replace(/\s+/g, ' ').trim();
const IW_STYLE = [['sd1.5:anime', 'anime'], ['sd1.5:classic', 'painted'], ['sd1.5:extra', 'realistic'], ['sd1.5:dream', 'digital'],
  ['pseudo', 'cgi'], ['cgi', 'cgi'], ['hollywood', 'cinematic'], ['cinematic', 'cinematic'], ['beautiful', 'beautiful'], ['dramatic', 'dramatic'],
  ['candid', 'candid'], ['noir drawing', 'noir'], ['noir', 'noir'], ['anime', 'anime'], ['comic', 'comic'], ['pulp', 'pulp'], ['dark', 'dark'],
  ['colorful', 'colorful'], ['cyberpunk', 'cyberpunk'], ['retro video', 'pixel'], ['pixel', 'pixel'], ['pencil', 'drawn'], ['digital', 'digital'],
  ['vector', 'vector'], ['retro', 'retro'], ['concept', 'concept'], ['pop art', 'popart'], ['popart', 'popart'], ['lego', 'lego'],
  ['minecraft', 'voxel'], ['2.5d', 'digital'], ['photo', 'realistic'], ['real', 'realistic']];
function mapInfiniteWorlds(o) {
  const looks = d => d ? [d.illustrAppearance, d.illustrClothes].filter(Boolean).join(', ') : '';
  const d = { title: o.title || '', description: o.description || '' };
  d.premise = (o.instructions || '').replace(/\bI am\b/g, 'the hero is').trim() || o.background || o.description || '';
  d.background = o.background || '';
  d.objective = (o.objective || '').trim();
  d.writing = o.authorStyle || '';
  d.firstAction = (o.firstInput || '').trim();
  const pcs = o.possibleCharacters || [];
  const pc = pcs[0];
  if (pc) {
    d.hero = pc.name || '';
    d.look = looks(pc.portraitPromptDetails) || '';
    if (pc.description) d.background = [d.background, `${pc.name}: ${pc.description}`].filter(Boolean).join('\n');
    const sk = pc.skills || {};
    d.skills = Object.entries(sk).map(([k, v]) => `${k} = ${v}`).join('\n');
    const tiv = pc.initialTrackedItemValues || [];
    if (tiv.length) d.track = tiv.map(t => typeof t === 'object' ? `${t.name || t.item || t.itemName} = ${t.value ?? t.initialValue ?? ''}` : '').filter(x => !/^undefined/.test(x)).join('\n');
  }
  if (!d.skills && Array.isArray(o.skills)) d.skills = o.skills.map(k => `${k} = 5`).join('\n');
  const cast = [];
  pcs.slice(1).forEach(c => cast.push(`${c.name} = ${looks(c.portraitPromptDetails) || (c.description || '').slice(0, 120)}; ${(c.description || '').slice(0, 140)}`));
  const others = o.otherCharacters || o.npcs || o.nonPlayerCharacters || [];
  (Array.isArray(others) ? others : []).forEach(c => { if (c && c.name) cast.push(`${c.name} = ${looks(c.portraitPromptDetails || c.imagePromptDetails) || field(c, ['appearance', 'description']).slice(0, 120)}; ${field(c, ['description', 'personality', 'role']).slice(0, 140)}`); });
  d.characters = cast.join('\n');
  const items = o.trackedItems || o.stateVariables || [];
  if (!d.track && Array.isArray(items) && items.length) d.track = items.map(t => `${field(t, ['name', 'itemName', 'title'])} = ${field(t, ['initialValue', 'initValue', 'value', 'defaultValue']) || '?'}`).filter(x => !x.startsWith(' =')).join('\n');
  d.events = (o.triggerEvents || []).map(t => typeof t === 'string' ? t : (() => {
    const c = field(t, ['condition', 'triggerCondition', 'when', 'description', 'name']);
    const e = field(t, ['instructions', 'effect', 'text', 'outcome', 'consequence', 'result']);
    return c ? `When ${c.replace(/^when\s+/i, '')}${e ? ' -> ' + e : ''}` : e;
  })()).filter(Boolean).join('\n');
  const kib = o.keywordInstructionBlocks || o.instructionBlocks || o.extraInstructionBlocks || [];
  const rules = (Array.isArray(kib) ? kib : []).map(b => typeof b === 'string' ? b : [field(b, ['keywords', 'keyword', 'name']), field(b, ['instructions', 'text', 'content'])].filter(Boolean).join(': ')).filter(Boolean);
  d.rules = rules.join('\n').slice(0, 1500);
  if (o.victoryCondition && o.victoryCondition.condition) { d.victory = o.victoryCondition.condition; d.victoryText = o.victoryCondition.text || ''; }
  if (o.defeatCondition && o.defeatCondition.condition) { d.defeat = o.defeatCondition.condition; d.defeatText = o.defeatCondition.text || ''; }
  // pictures
  const styleText = [o.imageModel, o.imageStyle, o.imageStyleCharacterPre, o.imageStyleCharacterPost, o.imageStyleNonCharacterPre].filter(Boolean).join(' ').toLowerCase();
  const key = (o.imageModel || '').toLowerCase().includes('sd1.5') ? 'sd1.5:' + (o.imageStyle || '').toLowerCase() : styleText;
  const hit = IW_STYLE.find(([k]) => key.includes(k));
  d.style = hit ? hit[1] : 'painted';
  const tags = [o.illustrationStyleCharacterHighPriority, o.illustrationStyleNonCharacterHighPriority, o.illustrationStyleCharacterLowPriority, o.illustrationStyleNonCharacterLowPriority]
    .flatMap(t => String(t || '').split(',')).map(t => t.trim()).filter(Boolean);
  d.extra = NO_REAL_FACES([...new Set(tags)].join(', ')).slice(0, 160);
  const ip = o.imagePromptDetails;
  if (ip) d.coverTags = NO_REAL_FACES([ip.illustrSubject, ip.illustrAppearance, ip.illustrClothes, ip.illustrExpressionPosition, ip.illustrSetting].filter(Boolean).join(', '));
  if (o.mature || o.nsfw) d.rules = (d.rules ? d.rules + '\n' : '') + 'Keep the story suitable for a general audience.';
  Object.keys(d).forEach(k => { if (!d[k]) delete d[k]; });
  return d;
}

function mapForeignWorld(root) {
  if (root && !Array.isArray(root) && (root.schemaVersion != null || root.possibleCharacters || 'illustrationStyleCharacterLowPriority' in root || root.firstInput != null)) return mapInfiniteWorlds(root);
  const o = Array.isArray(root) ? (root.find(x => x && typeof x === 'object') || {}) : root;
  const pairs = walk(o);
  const charPath = /\/(player|playercharacter|character|characters|possiblecharacters|othercharacters|npcs|npc)\b/;
  const d = {};
  d.title = pickStr(pairs, ['title', 'worldTitle', 'worldName', 'name', 'storyTitle'], charPath);
  d.description = pickStr(pairs, ['shortDescription', 'blurb', 'tagline', 'summary', 'worldDescription', 'description'], charPath);
  d.premise = pickStr(pairs, ['premise', 'setting', 'worldDescription', 'worldSetting', 'introduction', 'intro', 'firstInput', 'openingScene', 'scenario', 'prompt', 'story', 'description'], charPath);
  d.background = pickStr(pairs, ['background', 'backgroundStory', 'backstory', 'history', 'lore']);
  d.objective = pickStr(pairs, ['objective', 'goal', 'mainObjective', 'quest', 'mission']);
  d.writing = pickStr(pairs, ['descriptionInstructions', 'writingStyle', 'writingInstructions', 'style', 'tone', 'authorsNote']);
  const rules = [pickStr(pairs, ['instructions', 'mainInstructions', 'storytellerInstructions', 'aiInstructions', 'systemPrompt', 'gmInstructions', 'rules'])];
  // keyword instruction blocks (lorebooks): keep their text as rules
  pickArr(pairs, ['keywordInstructionBlocks', 'instructionBlocks', 'lorebook', 'loreBook', 'loreBooks', 'worldInfo', 'storyCards']).slice(0, 12).forEach(b => {
    const t = typeof b === 'string' ? b : field(b, ['instructions', 'text', 'content', 'value', 'entry', 'description']);
    const key = typeof b === 'object' ? field(b, ['keywords', 'keys', 'keyword', 'name', 'title']) : '';
    if (t) rules.push((key ? `About ${key}: ` : '') + t);
  });
  d.rules = rules.filter(Boolean).join('\n').slice(0, 1500);
  // player character (first playable one)
  const players = pickArr(pairs, ['possibleCharacters', 'playerCharacters', 'playableCharacters']);
  let pl = players[0] || (pairs.find(p => ['player', 'playercharacter', 'protagonist', 'mainCharacter'.toLowerCase()].includes(p.k) && p.v && typeof p.v === 'object') || {}).v || null;
  d.hero = (pl && field(pl, ['name', 'playerName', 'characterName'])) || pickStr(pairs, ['playerName', 'characterName', 'protagonistName']);
  d.look = (pl && field(pl, ['appearance', 'imageDescription', 'looks', 'portraitDescription', 'description'])) || pickStr(pairs, ['playerDescription', 'playerAppearance']);
  if (pl && !d.objective) d.objective = field(pl, ['objective', 'goal']);
  if (pl && !d.background) d.background = field(pl, ['background', 'backstory']);
  // skills
  let skills = pl && pl.skills ? pl.skills : null;
  const skillList = skills ? (Array.isArray(skills) ? skills : Object.entries(skills).map(([k, v]) => ({ name: k, value: v }))) : pickArr(pairs, ['skills', 'abilities', 'stats', 'attributes']);
  d.skills = skillList.map(x => typeof x === 'object' ? `${field(x, ['name', 'skill', 'title'])} = ${field(x, ['value', 'level', 'score', 'points', 'rank'])}` : '').filter(l => !/^ = |= $/.test(l) && l.length > 3).join('\n');
  // tracked items
  d.track = pickArr(pairs, ['trackedItems', 'stateVariables', 'trackedVariables', 'variables', 'items', 'inventory', 'resources']).map(x => {
    if (typeof x !== 'object') return '';
    const n = field(x, ['name', 'item', 'title', 'variable']); const v = field(x, ['initialValue', 'initValue', 'startValue', 'value', 'currentValue', 'default', 'amount', 'quantity']);
    return n ? `${n} = ${v || field(x, ['description']) || '?'}` : '';
  }).filter(Boolean).join('\n');
  // other characters
  d.characters = pickArr(pairs, ['otherCharacters', 'npcs', 'nonPlayerCharacters', 'characters', 'cast']).filter(x => x !== pl).map(x => {
    if (typeof x !== 'object') return '';
    const n = field(x, ['name']); if (!n || n === d.hero) return '';
    const look = field(x, ['appearance', 'imageDescription', 'looks', 'portraitDescription']);
    const role = field(x, ['description', 'role', 'personality', 'bio']);
    return `${n} = ${look || role.slice(0, 120)}${look && role ? '; ' + role.slice(0, 120) : ''}`;
  }).filter(Boolean).slice(0, 12).join('\n');
  // triggers -> events
  d.events = pickArr(pairs, ['triggers', 'triggerEvents', 'events', 'eventTriggers']).map(x => {
    if (typeof x === 'string') return x;
    const c = field(x, ['condition', 'when', 'trigger', 'description', 'name']); const e = field(x, ['effect', 'then', 'result', 'instructions', 'action', 'consequence', 'text']);
    return c ? `When ${c.replace(/^when\s+/i, '')}${e ? ' -> ' + e : ''}` : e;
  }).filter(Boolean).slice(0, 10).join('\n');
  // image style
  const img = [pickStr(pairs, ['imageStyle', 'imagePromptBeginning', 'imagePromptStart', 'artStyle', 'illustrationStyle']), pickStr(pairs, ['imagePromptEnding', 'imagePromptEnd'])].filter(Boolean).join(', ');
  if (img) {
    const low = img.toLowerCase();
    const st = [['pixel', /pixel/], ['anime', /anime|manga/], ['comic', /comic|graphic novel/], ['3d', /3d|render|pixar/],
      ['drawn', /pencil|ink|sketch|line art|drawn/], ['watercolor', /watercolou?r/], ['storybook', /storybook|children/],
      ['retro', /80s|retro|vintage|airbrush/], ['dark', /dark fantasy|grim|horror/], ['cinematic', /cinematic|film still|movie/],
      ['realistic', /photo|realistic|lifelike/], ['painted', /paint|illustration|fantasy art/]].find(([, rx]) => rx.test(low));
    d.style = st ? st[0] : 'custom';
    d.extra = img.split(/\s+/).slice(0, 18).join(' ');
  }
  d.negative = pickStr(pairs, ['negativePrompt', 'imageNegativePrompt', 'negative', 'avoidInImages']);
  if (!d.premise) d.premise = d.description || d.background || '';
  if (d.premise === d.description) d.description = '';
  Object.keys(d).forEach(k => { if (!d[k]) delete d[k]; });
  return d;
}

// ------------------------------------------------------------------ game model

// game  = { id, worldId, title, created, updated, turns[], summary, summaryUpTo, portraits{} }
// turn  = { id, action, note, status, error, v, versions[] }
// ver   = { narrative, choices, result, place, secret, focus, tags, pic, events[], changes[], state{} }
const cur = t => t && t.versions ? t.versions[t.v || 0] : null;

function initialState(w) {
  return { cast: parseCast(w.characters), track: parseKV(w.track), heroLook: w.look || '', place: '', fired: [] };
}
function stateBefore(g, idx) {
  for (let i = Math.min(idx, g.turns.length) - 1; i >= 0; i--) { const v = cur(g.turns[i]); if (v && v.state) return clone(v.state); }
  return initialState(state.world);
}
const curState = () => stateBefore(state.game, state.game.turns.length);

function worldForNative(st) {
  const w = state.world;
  st = st || curState();
  const fired = st.fired || [];
  return {
    title: w.title, premise: w.premise, background: w.background, objective: w.objective,
    hero: w.hero, hero_look: st.heroLook || w.look || '', skills: parseKV(w.skills),
    writing: w.writing, rules: w.rules, victory: w.victory, defeat: w.defeat, events: parseEvents(w.events).filter(e => !fired.includes(e.n)),
    cast: st.cast || {}, style: w.style, extra_style: w.extra, negative: w.negative || '', shape: w.shape, fast: w.fast !== false,
    face: w.face !== false, seed: w.seed || 4242, model: w.model || '', image_model: w.imageModel || '',
  };
}

function newGame(worldId) {
  const w = findWorld(worldId);
  if (!w.seed || w.seed === 4242) updateWorld(worldId, { seed: Math.floor(Math.random() * 2e9) });
  const n = allGames().filter(g => g.worldId === worldId).length;
  return { id: 'g' + uid(), worldId, title: w.title + (n ? ` ${n + 1}` : ''), created: Date.now(), updated: Date.now(), turns: [], summary: '', summaryUpTo: 0, portraits: {} };
}

function startGame(worldId) {
  state.world = findWorld(worldId);
  state.game = newGame(worldId);
  saveGame();
  show('screen-chat');
  renderChat();
  runTurn({ opening: true });
}

function openGame(id) {
  const g = loadGame(id); if (!g) return;
  state.game = g; state.world = findWorld(g.worldId);
  if (!state.world) { toast('This story’s world is gone'); return; }
  show('screen-chat');
  renderChat();
  // pictures that were still waiting when the app closed
  g.turns.forEach(t => { const v = cur(t); if (v && v.pic && (v.pic.status === 'queued' || v.pic.status === 'painting')) queueTurnPic(t.id); });
}

// ------------------------------------------------------------------ a turn

async function runTurn({ opening = false, action = '', note = '', regenTurnId = null }) {
  if (state.busy) return;
  if (!engineStatus().llm) { toast('Get the story AI first (home screen)'); goHome('stories'); return; }
  if (state.summaryJob) { setBusy(true, 'Updating the story summary'); try { await state.summaryJob; } catch (e) {} }
  const g = state.game;
  let turn, idx;
  if (regenTurnId) {
    idx = g.turns.findIndex(t => t.id === regenTurnId); turn = g.turns[idx];
    opening = turn.opening || !turn.action; action = turn.action || ''; note = turn.note || '';
  } else {
    if (opening && !action) action = state.world.firstAction || '';
    turn = { id: uid(), opening, action: action || null, note, status: 'writing', v: 0, versions: [] };
    g.turns.push(turn); idx = g.turns.length - 1;
  }
  turn.status = 'writing'; turn.error = '';
  const before = stateBefore(g, idx);
  const history = g.turns.slice(0, idx).map(t => ({ action: t.action || '', narrative: (cur(t) || {}).narrative || '' })).filter(t => t.narrative);
  setBusy(true, 'The storyteller is writing');
  renderChat();
  try {
    const r = await nativeCall('turn', {
      world: worldForNative(before), state: { cast: before.cast, track: before.track, hero_look: before.heroLook, place: before.place },
      summary: g.summary, history: history.slice(-4), action, note, opening, llm: state.prefs.llm,
      story_settings: state.prefs.story || {},
    });
    const st = clone(before);
    const changes = [];
    for (const [k, v] of Object.entries(r.new_cast || {})) if (!st.cast[k]) { st.cast[k] = v; changes.push('New: ' + k); }
    for (const [k, v] of Object.entries(r.changed || {})) {
      if (/^hero$/i.test(k) || k.toLowerCase() === String(state.world.hero).toLowerCase()) { if (st.heroLook) changes.push('Your look changed'); st.heroLook = v; }
      else { st.cast[k] = v; changes.push(k + ' looks different'); }
    }
    for (const [k, v] of Object.entries(r.track || {})) {
      const key = Object.keys(st.track).find(x => x.toLowerCase() === k.toLowerCase()) || k;
      if (st.track[key] !== v) { changes.push(`${key}: ${st.track[key] != null ? st.track[key] + ' → ' : ''}${v}`); st.track[key] = v; }
    }
    const evs = parseEvents(state.world.events);
    const firedNow = (r.events || []).filter(n => evs.some(e => e.n === n) && !st.fired.includes(n));
    st.fired.push(...firedNow);
    const placeChanged = r.place && r.place !== st.place;
    if (r.place) st.place = r.place;
    const ver = {
      narrative: r.narrative, choices: r.choices || [], result: r.result || 'SUCCESS', place: r.place || '', secret: r.secret || '',
      end: (!opening && idx >= 3) ? (r.end || '') : '', focus: r.focus || '', tags: r.picture || '', events: firedNow.map(n => evs.find(e => e.n === n).text), changes, state: st, pic: null,
    };
    if (ver.tags && wantPicture(g, idx, ver, placeChanged, Object.keys(r.new_cast || {}).length > 0)) ver.pic = { status: 'queued' };
    turn.versions.push(ver); turn.v = turn.versions.length - 1; turn.status = 'done';
    saveGame(g);
    if (ver.pic) queueTurnPic(turn.id);
    maybeSummarize(g);
  } catch (e) {
    turn.status = 'error'; turn.error = e.message;
    if (!turn.versions.length && !regenTurnId) { /* keep the failed turn so “Try again” can redo it */ }
  }
  setBusy(false);
  if (state.game === g) renderChat();
}

// Picture options: every turn / new things only / off (Infinite Worlds' illustration options).
function wantPicture(g, idx, ver, placeChanged, newChar) {
  const mode = state.world.illustrate || 'every';
  if (mode === 'off') return false;
  if (mode === 'every' || idx === 0) return true;
  if (placeChanged || newChar) return true;
  const f = (ver.focus || '').toLowerCase();
  if (f && f !== 'scene') return !g.turns.slice(0, idx).some(t => { const v = cur(t); return v && v.pic && (v.focus || '').toLowerCase() === f; });
  return false;
}

// Summary AI: on turn 8 and every 6 turns after; the last 4 turns stay word for word.
function maybeSummarize(g) {
  const n = g.turns.filter(t => cur(t)).length;
  if (n < 8 || (n - 8) % 6 !== 0) return;
  const upto = n - 4;
  const turns = g.turns.slice(g.summaryUpTo || 0, upto).map(t => ({ action: t.action || '', narrative: (cur(t) || {}).narrative || '' }));
  if (!turns.length) return;
  state.summaryJob = nativeCall('summarize', { summary: g.summary || '', turns, llm: state.prefs.llm }).then(r => {
    g.summary = r.summary; g.summaryUpTo = upto; saveGame(g);
  }).catch(() => {}).finally(() => { state.summaryJob = null; });
}

let busyTimer = null, busySince = 0;
function setBusy(on, text) {
  state.busy = on; state.busyText = text || '';
  clearInterval(busyTimer);
  if (on) {
    busySince = Date.now();
    busyTimer = setInterval(() => {
      const t = Math.floor((Date.now() - busySince) / 1000);
      const e = document.querySelector('.typing em');
      if (e) e.textContent = `${state.busyText}… ${Math.floor(t / 60)}:${String(t % 60).padStart(2, '0')}${currentLlm() === 'big' ? ' (big story AI: 1–3 min)' : ''}`;
    }, 1000);
  }
  $('send-btn').disabled = on;
  const typing = document.querySelector('.typing em');
  if (typing) typing.textContent = state.busyText + '…';
}

// ------------------------------------------------------------------ painting (one at a time)

let paintChain = Promise.resolve();
const painting = { jobs: [] };   // {key, label, msg, pct, state: 'waiting'|'painting'}

// One percentage for the whole job: start 2%, model load 8%, painting 10-90%, face fix 90-100%.
function progressPct(msg) {
  const m = /(\d+)\s*\/\s*(\d+)/.exec(msg || '');
  const frac = m ? Math.min(1, +m[1] / Math.max(1, +m[2])) : 0;
  if (/^Face/i.test(msg)) return Math.round(90 + 10 * frac);
  if (/Fixing a face/i.test(msg)) return 90;
  if (/^Painting/i.test(msg)) return Math.round(10 + 80 * frac);
  if (/Loading/i.test(msg)) return 8;
  if (/Starting/i.test(msg)) return 3;
  return 1;
}
function friendlyMsg(msg) {
  if (/^Painting/i.test(msg)) return 'Painting';
  if (/^Face|Fixing a face/i.test(msg)) return 'Fixing faces';
  if (/Loading/i.test(msg)) return msg.replace(/^Loading /, 'Loading model ');
  if (/Starting/i.test(msg)) return 'Starting';
  if (/Downloading/i.test(msg)) return 'Downloading';
  return msg || 'Painting';
}
function jobFor(key) { return painting.jobs.find(j => j.key === key); }

const PIC_DEFAULTS = { auto_engine: 'sdxl', sdxl_steps: 6, sdxl_cfg: 1, sdxl_scheduler: 'lcm', styles: null, framing: null, skip_lora_words: null, quality: '', negative: null, fast_steps: 8, fast_cfg: 1.5, use_card: true, steps: 20, cfg: 7, scheduler: 'dpm_karras', face: true, loras_auto: true, max_loras: 2, skip_loras: '', safety_mode: 'explicit', safety_negative: null, safety_triggers: '', safety_swap: true, keep_clothed: true };
function picSettings() {
  const p = Object.assign({}, PIC_DEFAULTS, state.prefs.pics || {});
  const out = Object.assign({}, p);
  if (p.negative == null) delete out.negative;          // engine default
  ['styles', 'framing', 'skip_lora_words', 'safety_negative'].forEach(k => { if (p[k] == null) delete out[k]; });
  if (!p.quality) delete out.quality;
  return out;
}
function paintJob(payload, onMsg, label, key) {
  payload.settings = picSettings();
  key = key || payload.file;
  const job = { key, label: label || 'Picture', msg: 'Waiting', pct: 0, state: 'waiting' };
  painting.jobs.push(job);
  renderPainting();
  const run = () => {
    job.state = 'painting'; job.msg = 'Starting'; job.pct = 1; renderPainting();
    if (onMsg) onMsg('Starting', 1);
    return nativeCall('paint', payload, msg => {
      job.msg = msg; job.pct = Math.max(job.pct, progressPct(msg));
      renderPainting();
      if (onMsg) onMsg(msg, job.pct);
    });
  };
  const p = paintChain.then(run, run);
  paintChain = p.catch(() => {});
  const done = () => { painting.jobs = painting.jobs.filter(j => j !== job); renderPainting(); refreshPaintTargets(key); };
  p.then(done, done);
  return p;
}

function renderPainting() {
  const box = $('painting');
  const active = painting.jobs.find(j => j.state === 'painting') || painting.jobs[0];
  if (!active) { box.classList.add('hidden'); return; }
  const waiting = painting.jobs.length - 1;
  $('painting-text').textContent = `${active.icon || '🎨'} ${active.label} · ${active.state === 'waiting' ? 'waiting' : friendlyMsg(active.msg)}${waiting > 0 ? ` (+${waiting} waiting)` : ''}`;
  $('painting-pct').textContent = active.pct + '%';
  $('painting-fill').style.width = active.pct + '%';
  box.classList.remove('hidden');
  // live overlays on covers and portraits
  painting.jobs.forEach(j => {
    document.querySelectorAll(`[data-paint-key="${CSS.escape(j.key)}"] .pct-text`).forEach(e => { e.textContent = (j.state === 'waiting' ? 'Waiting' : j.pct + '%'); });
    document.querySelectorAll(`[data-paint-key="${CSS.escape(j.key)}"] .fill`).forEach(e => { e.style.width = j.pct + '%'; });
  });
}
function refreshPaintTargets(key) {
  if ($('screen-home').classList.contains('active') && state.tab === 'worlds') renderWorlds();
  if ($('sheet').classList.contains('open')) renderSheet();
}
const coverWaitHtml = key => { const j = jobFor(key); return j ? `<div class="cover-wait" data-paint-key="${esc(key)}"><div class="spinner"></div><span class="pct-text">${j.state === 'waiting' ? 'Waiting' : j.pct + '%'}</span><div class="bar"><div class="fill" style="width:${j.pct}%"></div></div></div>` : ''; };

function findTurn(turnId) {
  if (state.game) { const t = state.game.turns.find(x => x.id === turnId); if (t) return { g: state.game, t }; }
  for (const g of allGames()) { const t = g.turns.find(x => x.id === turnId); if (t) return { g, t }; }
  return null;
}

function queueTurnPic(turnId, redo = false) {
  const found = findTurn(turnId); if (!found) return;
  const { g, t } = found;
  const ver = cur(t); if (!ver || !ver.tags) return;
  const vIndex = t.v;
  const oldFile = ver.pic && ver.pic.file;
  ver.pic = { status: 'queued', file: oldFile };
  renderPic(t);
  const w = findWorld(g.worldId);
  const prevWorld = state.world; state.world = w;
  const payload = { world: worldForNative(ver.state), tags: ver.tags, focus: ver.focus, turn: g.turns.indexOf(t), redo, file: `${g.id}_${t.id}_${uid()}` };
  state.world = prevWorld;
  paintJob(payload, (msg, pct) => { if (t.versions[vIndex] === ver) { ver.pic = { status: 'painting', msg, pct, file: oldFile }; renderPic(t); } },
    `Turn ${g.turns.indexOf(t) + 1} picture`)
    .then(r => {
      ver.pic = { status: 'done', file: r.file, model: r.model_name || r.model, seed: r.seed, seconds: r.seconds, prompt: r.prompt,
        negative: r.negative, steps: r.steps, cfg: r.cfg, scheduler: r.scheduler, loras: r.loras };
      if (!w.model && r.model && !w.imageModel) updateWorld(w.id, { model: r.model });   // one model per world keeps the look
    })
    .catch(e => { ver.pic = { status: 'error', msg: e.message, file: oldFile }; })
    .finally(() => {
      const live = state.game && state.game.id === g.id ? state.game : g;
      if (live !== g) { const lt = live.turns.find(x => x.id === t.id); if (lt && lt.versions[vIndex]) lt.versions[vIndex].pic = ver.pic; }
      saveGame(live);
      renderPic(t);
      if (redo || oldFile) gcPics();
    });
}

async function paintCover(worldId) {
  const w = findWorld(worldId);
  if (!engineStatus().llm) { toast('Get the story AI first'); return; }
  const key = 'cover:' + worldId;
  if (jobFor(key)) { toast('The cover is already being painted'); return; }
  painting.jobs.push({ key, label: 'Cover: ' + w.title, msg: 'Planning the picture', pct: 0, state: 'painting' });
  renderPainting(); refreshPaintTargets();
  const planJob = painting.jobs[painting.jobs.length - 1];
  try {
    const tags = w.coverTags || (await nativeCall('tags', { text: `${w.title}. ${w.premise}` })).tags;
    const prev = state.world; state.world = w;
    const payload = { world: worldForNative(initialState(w)), tags, focus: w.coverTags ? '' : 'scene', turn: 0, redo: true, file: `cover_${w.id}_${uid()}` };
    state.world = prev;
    painting.jobs = painting.jobs.filter(j => j !== planJob);
    const r = await paintJob(payload, null, 'Cover: ' + w.title, key);
    updateWorld(worldId, { cover: r.file });
    gcPics();
    toast('Cover ready: ' + w.title);
    if ($('screen-home').classList.contains('active')) goHome();
  } catch (e) { toast('Cover failed: ' + e.message); }
  painting.jobs = painting.jobs.filter(j => j !== planJob); renderPainting(); refreshPaintTargets();
}

async function paintPortrait(name) {
  const g = state.game, st = curState();
  const isHero = name === '__hero';
  const look = isHero ? st.heroLook : st.cast[name];
  if (!look) { toast('No looks known yet'); return; }
  const key = 'portrait:' + g.id + ':' + name;
  if (jobFor(key)) { toast('That portrait is already being painted'); return; }
  const payload = {
    world: worldForNative(st), focus: isHero ? 'hero' : name,
    tags: `${isHero ? 'the hero' : name}, upper body, looking at the viewer, ${st.place || 'simple background'}`,
    turn: 99, redo: true, file: `portrait_${g.id}_${uid()}`,
  };
  try {
    const pr = paintJob(payload, null, 'Portrait: ' + (isHero ? state.world.hero : name), key);
    renderSheet();
    const r = await pr;
    g.portraits = g.portraits || {};
    g.portraits[name] = r.file;
    saveGame(g); gcPics();
    if ($('sheet').classList.contains('open')) renderSheet();
  } catch (e) { toast('Portrait failed: ' + e.message); }
}

// delete picture files nothing points to any more
function gcPics() {
  if (!NATIVE) return;
  const used = new Set();
  allWorlds().forEach(w => w.cover && used.add(w.cover));
  allGames().forEach(g => {
    Object.values(g.portraits || {}).forEach(f => used.add(f));
    g.turns.forEach(t => (t.versions || []).forEach(v => v.pic && v.pic.file && used.add(v.pic.file)));
  });
  try { JSON.parse(NATIVE.listPics()).forEach(f => { if (!used.has(f)) NATIVE.deletePic(f); }); } catch (e) {}
}

// ------------------------------------------------------------------ chat rendering

function renderChat() {
  const g = state.game, w = state.world;
  const st = curState();
  $('chat-title').textContent = g.title || w.title;
  $('chat-sub').textContent = [`Turn ${g.turns.filter(t => cur(t)).length}`, st.place].filter(Boolean).join(' · ');
  $('chat-avatar').innerHTML = avatarHtml(lastPic(g) || w.cover, w.emoji);
  const tr = Object.entries(st.track || {});
  $('track-strip').innerHTML = tr.map(([k, v]) => `<span>${esc(k)}: <b>${esc(v)}</b></span>`).join('');
  $('track-strip').classList.toggle('hidden', !tr.length);
  $('director').classList.toggle('hidden', !state.prefs.storyteller);
  $('director-btn').classList.toggle('on', state.prefs.storyteller);

  const feed = $('feed');
  feed.innerHTML = '';
  g.turns.forEach((t, i) => feed.appendChild(turnEl(t, i, i === g.turns.length - 1)));
  feed.scrollTop = feed.scrollHeight;

  const last = g.turns[g.turns.length - 1];
  const chips = $('chips'); chips.innerHTML = '';
  const lv = cur(last);
  if (last && last.status === 'done' && lv && !state.busy) {
    lv.choices.forEach(c => {
      const b = document.createElement('button'); b.textContent = c;
      b.onclick = () => { $('action-input').value = c; autoGrow($('action-input')); send(); };
      b.oncontextmenu = e => { e.preventDefault(); $('action-input').value = c; $('action-input').focus(); };
      chips.appendChild(b);
    });
  }
  $('send-btn').disabled = state.busy;
}

function turnEl(t, i, isLast) {
  const wrap = document.createElement('div');
  wrap.id = 'turn-' + t.id;
  wrap.dataset.index = i;
  const v = cur(t);
  let html = '';
  if (t.action) {
    html += `<div class="msg me"><div class="bubble-me">${esc(t.action)}</div>`;
    if (state.prefs.storyteller && t.note) html += `<div class="director-note">🎬 ${esc(t.note)}</div>`;
    if (v && t.status === 'done') html += `<div class="result ${v.result}">${RESULT_TEXT[v.result] || ''}</div>`;
    html += `</div>`;
  }
  if (t.status === 'writing') {
    html += `<div class="msg"><div class="typing"><i></i><i></i><i></i><em>${esc(state.busyText || 'The storyteller is writing')}…</em></div></div>`;
  } else if (t.status === 'error' && !v) {
    html += `<div class="msg"><div class="err-card">The storyteller had a problem: ${esc(t.error)}<div style="margin-top:8px"><button class="soft-btn retry">Try again</button></div></div></div>`;
  } else if (v) {
    const n = t.versions.length;
    html += `<div class="msg"><div class="story-card">
      <div class="pic-slot"></div>
      ${v.place ? `<div class="place">📍 ${esc(v.place)}</div>` : ''}
      <div class="text">${paras(v.narrative)}</div>
      ${(v.changes.length || v.events.length) ? `<div class="changes">${v.changes.map(c => `<span>${esc(c)}</span>`).join('')}${v.events.map(e => `<span class="event">⚡ ${esc(e.split('->').pop().trim())}</span>`).join('')}</div>` : ''}
      ${v.end ? `<div class="secret" style="background:${v.end === 'WIN' ? '#e9f4ec;color:#3f7d4f' : '#f8e9e5;color:#a3442f'}"><b>${v.end === 'WIN' ? '🏆 Victory!' : '💀 Defeat'}</b> ${esc((v.end === 'WIN' ? state.world.victoryText : state.world.defeatText) || (v.end === 'WIN' ? 'You won this story. You can keep playing if you like.' : 'Your adventure ends here. Go back a turn, or keep playing.'))}</div>` : ''}
      ${state.prefs.storyteller && v.secret ? `<div class="secret">🤫 ${esc(v.secret)}</div>` : ''}
      <div class="card-foot">
        ${isLast && n > 1 ? `<button class="prev">‹</button><span class="ver">${t.v + 1}/${n}</span><button class="next">›</button>` : ''}
        ${isLast ? `<button class="regen" title="Write it again">↻</button>` : ''}
        <span class="grow"></span>
        ${t.status === 'error' ? `<span class="err small" style="color:var(--bad)">Rewrite failed</span>` : ''}
        <button class="more" title="More">⋯</button>
      </div></div></div>`;
  }
  wrap.innerHTML = html;
  const q = s => wrap.querySelector(s);
  if (q('.retry')) q('.retry').onclick = () => { state.game.turns.splice(i, 1); runTurn(t.opening || !t.action ? { opening: true } : { action: t.action, note: t.note }); };
  if (q('.regen')) q('.regen').onclick = () => runTurn({ regenTurnId: t.id });
  if (q('.prev')) q('.prev').onclick = () => switchVersion(t, -1);
  if (q('.next')) q('.next').onclick = () => switchVersion(t, 1);
  if (q('.more')) q('.more').onclick = () => turnMenu(t);
  const me = q('.bubble-me');
  if (me) me.onclick = () => actionMenu(t);
  setTimeout(() => renderPic(t), 0);
  return wrap;
}

function renderPic(t) {
  const slot = document.querySelector('#turn-' + t.id + ' .pic-slot');
  if (!slot) return;
  const v = cur(t), p = v && v.pic;
  if (!p) { slot.innerHTML = ''; return; }
  const shape = (state.world && state.world.shape) || 'wide';
  const img = p.file ? `<img src="${picUrl(p.file)}" alt="">` : '';
  if (p.status === 'done') {
    slot.innerHTML = `<div class="pic ${shape}">${img}</div>`;
    slot.querySelector('img').onclick = () => openViewer(t);
  } else if (p.status === 'error') {
    slot.innerHTML = `<div class="pic ${shape}">${img}<div class="pic-wait"><span class="err">Picture failed: ${esc(p.msg)}</span><button class="soft-btn">Try again</button></div></div>`;
    slot.querySelector('button').onclick = () => queueTurnPic(t.id, true);
  } else {
    const pct = p.pct || 0;
    slot.innerHTML = `<div class="pic ${shape}">${img}<div class="pic-wait" style="${p.file ? 'background:rgba(247,236,214,.75)' : ''}"><div class="spinner"></div><span>${esc(p.status === 'queued' ? 'Picture waiting its turn' : `${friendlyMsg(p.msg)} · ${pct}%`)}</span>${p.status === 'queued' ? '' : `<div class="bar"><div class="fill" style="width:${pct}%"></div></div>`}</div></div>`;
  }
}

function switchVersion(t, d) {
  const n = t.versions.length;
  t.v = ((t.v || 0) + d + n) % n;
  saveGame(); renderChat();
}

function turnMenu(t) {
  const v = cur(t), i = state.game.turns.indexOf(t);
  actionSheet(`Turn ${i + 1}`, [
    v.tags && { icon: '🎨', label: v.pic ? 'New picture' : 'Paint this scene', run: () => queueTurnPic(t.id, true) },
    v.pic && v.pic.file && { icon: '⤓', label: 'Save picture to Gallery', run: () => toast(NATIVE && NATIVE.saveToGallery(v.pic.file) ? 'Saved to Gallery (Easel/Stories)' : 'Could not save') },
    { icon: '✎', label: 'Edit the text', run: async () => {
      const txt = await askText('Edit what happened (the storyteller uses your version from now on).', v.narrative);
      if (txt != null && txt.trim()) { v.narrative = txt.trim(); saveGame(); renderChat(); }
    } },
    i < state.game.turns.length - 1 && { icon: '⏪', label: 'Go back to this turn', run: async () => {
      if (await confirmBox(`Go back to turn ${i + 1}? Later turns are deleted. (Use “Save a copy” first to keep them.)`, 'Go back')) rewindTo(i);
    } },
    { icon: '⧉', label: 'Copy the text', run: () => copyText(v.narrative) },
  ]);
}

function actionMenu(t) {
  const i = state.game.turns.indexOf(t);
  actionSheet('Your action', [
    { icon: '✎', label: 'Edit and send again', run: async () => {
      if (state.busy) return;
      if (i < state.game.turns.length - 1 && !await confirmBox('This deletes the turns after it. Go on?', 'Go on')) return;
      const a = t.action; rewindTo(i - 1); $('action-input').value = a; autoGrow($('action-input')); $('action-input').focus();
    } },
    { icon: '⧉', label: 'Copy', run: () => copyText(t.action) },
  ]);
}

function rewindTo(i) {
  state.game.turns = state.game.turns.slice(0, i + 1);
  if ((state.game.summaryUpTo || 0) > state.game.turns.length) { state.game.summary = ''; state.game.summaryUpTo = 0; }
  saveGame(); gcPics(); renderChat();
}

function openViewer(t) {
  const p = cur(t).pic;
  $('viewer-img').src = picUrl(p.file);
  $('viewer-info').textContent = `${p.model || ''} · ${p.steps || '?'} steps · CFG ${p.cfg || '?'} · ${p.scheduler || ''} · seed ${p.seed || ''} · ${p.seconds || '?'} s` +
    (p.loras && p.loras.length ? `\nLoRAs: ${p.loras.join(', ')}` : '') +
    (p.prompt ? `\n\nPrompt: ${p.prompt}` : '') + (p.negative ? `\n\nNegative: ${p.negative}` : '');
  $('viewer-save').onclick = () => toast(NATIVE && NATIVE.saveToGallery(p.file) ? 'Saved to Gallery (Easel/Stories)' : 'Could not save');
  $('viewer-redo').onclick = () => { $('viewer').classList.add('hidden'); queueTurnPic(t.id, true); };
  $('viewer').classList.remove('hidden');
}

// ------------------------------------------------------------------ sending

function send() {
  const action = $('action-input').value.trim();
  if (!action || state.busy) return;
  const note = state.prefs.storyteller ? $('director-input').value.trim() : '';
  $('action-input').value = ''; $('director-input').value = '';
  autoGrow($('action-input'));
  runTurn({ action, note });
}
function autoGrow(el) { el.style.height = 'auto'; el.style.height = Math.min(el.scrollHeight, 120) + 'px'; }

// ------------------------------------------------------------------ character sheet

function openSheet() { renderSheet(); $('sheet').classList.add('open'); $('sheet-backdrop').classList.remove('hidden'); }
function closeSheet() { $('sheet').classList.remove('open'); $('sheet-backdrop').classList.add('hidden'); }

// Storyteller edits change the state after the latest turn (or the start state).
function editState(fn) {
  const g = state.game;
  const last = [...g.turns].reverse().find(t => cur(t) && cur(t).state);
  if (last) fn(cur(last).state);
  else { const st = initialState(state.world); fn(st); updateWorld(state.world.id, { look: st.heroLook, track: Object.entries(st.track).map(([k, v]) => `${k} = ${v}`).join('\n'), characters: Object.entries(st.cast).map(([k, v]) => `${k} = ${v}`).join('\n') }); }
  saveGame(); renderChat(); renderSheet();
}

function renderSheet() {
  const g = state.game, w = state.world, st = curState();
  const sto = state.prefs.storyteller;
  const portrait = key => {
    const pk = 'portrait:' + g.id + ':' + key, j = jobFor(pk);
    const img = g.portraits && g.portraits[key] ? `<img src="${picUrl(g.portraits[key])}" alt="">` : '👤';
    return img + (j ? `<span class="pct" data-paint-key="${esc(pk)}"><span class="pct-text">${j.state === 'waiting' ? '…' : j.pct + '%'}</span></span>` : '');
  };
  const skills = Object.entries(parseKV(w.skills));
  const track = Object.entries(st.track || {});
  const lastV = [...g.turns].reverse().map(cur).find(Boolean);
  const evs = parseEvents(w.events);
  let h = `<div class="sec"><h4>You</h4>
    <div class="person"><div class="avatar">${portrait('__hero')}</div><div class="who"><b>${esc(w.hero)}</b><span>${esc(st.heroLook || 'Looks not set yet')}</span>
    <div class="acts"><button data-portrait="__hero">🎨 Portrait</button>${sto ? '<button data-edit-look="__hero">✎ Looks</button>' : ''}</div></div></div>
    ${w.objective ? `<p><b>Goal:</b> ${esc(w.objective)}</p>` : ''}
    ${w.background ? `<p class="muted">${esc(w.background)}</p>` : ''}</div>`;
  if (skills.length) h += `<div class="sec"><h4>Skills</h4>${skills.map(([k, v]) => `<div class="kv"><span>${esc(k)}</span><b>${esc(v)}</b></div>`).join('')}</div>`;
  h += `<div class="sec"><h4>Tracked${sto ? '<button id="add-track">+ Add</button>' : ''}</h4>${track.length ? track.map(([k, v]) => `<div class="kv"><span>${esc(k)}</span><b>${esc(v)}</b>${sto ? `<button data-edit-track="${esc(k)}" style="background:none;border:none;color:var(--accent-dark)">✎</button>` : ''}</div>`).join('') : '<p class="muted">Nothing tracked in this world.</p>'}</div>`;
  const cast = Object.entries(st.cast || {});
  h += `<div class="sec"><h4>Characters met</h4>${cast.length ? cast.map(([k, v]) => `<div class="person"><div class="avatar">${portrait(k)}</div><div class="who"><b>${esc(k)}</b><span>${esc(v)}</span>
    <div class="acts"><button data-portrait="${esc(k)}">🎨 Portrait</button>${sto ? `<button data-edit-look="${esc(k)}">✎ Looks</button>` : ''}</div></div></div>`).join('') : '<p class="muted">No one yet.</p>'}</div>`;
  if (evs.length) h += `<div class="sec"><h4>Events</h4>${evs.map(e => `<p>${st.fired.includes(e.n) ? '✓' : '○'} ${sto || st.fired.includes(e.n) ? esc(e.text) : '<span class="muted">A hidden event</span>'}</p>`).join('')}</div>`;
  if (g.summary) h += `<div class="sec"><h4>Story so far</h4><p>${esc(g.summary)}</p></div>`;
  if (sto && lastV && lastV.secret) h += `<div class="sec"><h4>Secret info</h4><p>${esc(lastV.secret)}</p></div>`;
  $('sheet-body').innerHTML = h;
  $('sheet-body').querySelectorAll('[data-portrait]').forEach(b => { b.onclick = () => paintPortrait(b.dataset.portrait); });
  $('sheet-body').querySelectorAll('[data-edit-look]').forEach(b => {
    b.onclick = async () => {
      const k = b.dataset.editLook, hero = k === '__hero';
      const v = await askText(`Looks of ${hero ? w.hero : k} (pictures use this)`, hero ? st.heroLook : st.cast[k]);
      if (v != null) editState(s => { if (hero) s.heroLook = v.trim(); else s.cast[k] = v.trim(); });
    };
  });
  $('sheet-body').querySelectorAll('[data-edit-track]').forEach(b => {
    b.onclick = async () => { const k = b.dataset.editTrack; const v = await askText(k, st.track[k]); if (v != null) editState(s => { if (v.trim()) s.track[k] = v.trim(); else delete s.track[k]; }); };
  });
  if ($('add-track')) $('add-track').onclick = async () => {
    const v = await askText('New tracked item, like “Torches = 3”', ''); if (!v) return;
    const kv = parseKV(v); editState(s => Object.assign(s.track, kv));
  };
}

// ------------------------------------------------------------------ settings

const SCHEDULERS = ['dpm', 'dpm_karras', 'dpm_sde', 'dpm_sde_karras', 'euler', 'euler_karras', 'euler_a', 'euler_a_karras'];
function openSettings() {
  const st = engineStatus(true);
  const p = Object.assign({}, PIC_DEFAULTS, state.prefs.pics || {});
  $('s-negative').value = p.negative == null ? (st.default_negative || '') : p.negative;
  $('s-quality').value = p.quality || st.default_quality || '';
  $('s-auto-engine').value = p.auto_engine || 'sdxl';
  $('s-safety-mode').value = p.safety_mode || 'explicit';
  $('s-safety-neg').value = p.safety_negative ?? (st.safety_negative || '');
  $('s-safety-trig').value = p.safety_triggers || '';
  $('s-safety-swap').checked = p.safety_swap !== false;
  $('s-keep-clothed').checked = p.keep_clothed !== false;
  $('s-safety').textContent = 'Fixed, cannot be changed: a picture that is sexual and names a child or teen is not painted, a non-sexual picture that names a child or teen always gets "fully clothed", and the story AI never writes sexual content with anyone under 18.';
  $('s-fast-steps').value = p.fast_steps; $('s-fast-cfg').value = p.fast_cfg;
  $('s-use-card').checked = p.use_card; $('s-steps').value = p.steps; $('s-cfg').value = p.cfg;
  $('s-scheduler').innerHTML = SCHEDULERS.map(x => `<option${x === p.scheduler ? ' selected' : ''}>${x}</option>`).join('');
  $('s-manual').classList.toggle('hidden', p.use_card);
  $('s-face').checked = p.face; $('s-loras-auto').checked = p.loras_auto;
  $('s-sdxl-steps').value = p.sdxl_steps; $('s-sdxl-cfg').value = p.sdxl_cfg;
  $('s-sdxl-scheduler').innerHTML = ['lcm', ...SCHEDULERS].map(x => `<option${x === p.sdxl_scheduler ? ' selected' : ''}>${x}</option>`).join('');
  chipRow('s-max-loras', [['0', 'None'], ['1', '1'], ['2', '2'], ['3', '3'], ['4', '4']], String(p.max_loras));
  $('s-skip').value = p.skip_loras.split(',').map(x => x.trim()).filter(Boolean).join('\n');
  $('s-lora-note').textContent = `Installed LoRAs: ${(st.lora_names || []).join(', ') || 'none'}. Face, skin, portrait, UI, map and texture LoRAs are always skipped in stories.`;
  $('s-skip-words').value = p.skip_lora_words == null ? (st.default_skip_lora_words || '') : p.skip_lora_words;
  const fr = Object.assign({}, st.default_framing || {}, p.framing || {});
  $('s-frame-solo').value = fr.solo || ''; $('s-frame-group').value = fr.group || ''; $('s-frame-scene').value = fr.scene || '';
  renderStyleEditors(p.styles);
  const sto = state.prefs.story || {};
  $('s-system').value = sto.system || st.default_system || '';
  $('s-opening').value = sto.opening || st.default_opening || '';
  $('s-adults').textContent = st.adults_rule ? `Always added after your instructions: "${st.adults_rule}"` : '';
  renderLlmList();
  show('screen-settings');
  $('screen-settings').querySelector('.editor-body').scrollTop = 0;
}
function renderStyleEditors(over) {
  const st = engineStatus(), def = st.default_styles || {};
  $('s-styles').innerHTML = STYLES.filter(([k]) => k !== 'custom').map(([k, label]) => {
    const d = def[k] || { words: '', neg: '' }, o = (over || {})[k] || {};
    return `<div class="style-edit" data-style="${k}"><b>${esc(label)}</b>
      <textarea rows="2" class="sw" placeholder="style words">${esc(o.words != null ? o.words : d.words)}</textarea>
      <textarea rows="2" class="sn" placeholder="leaves out">${esc(o.neg != null ? o.neg : d.neg)}</textarea></div>`;
  }).join('');
}
function readStyleEditors() {
  const def = engineStatus().default_styles || {}, out = {};
  document.querySelectorAll('#s-styles .style-edit').forEach(e => {
    const k = e.dataset.style, d = def[k] || {}, w = e.querySelector('.sw').value.trim(), n = e.querySelector('.sn').value.trim();
    const o = {};
    if (w !== (d.words || '')) o.words = w;
    if (n !== (d.neg || '')) o.neg = n;
    if (Object.keys(o).length) out[k] = o;
  });
  return Object.keys(out).length ? out : null;
}
function renderLlmList() {
  const st = engineStatus(true), cur = currentLlm();
  const rows = [
    ['big', 'Big (7B)', 'Best stories · 1–3 min a turn · 5.1 GB', st.big],
    ['smart', 'Smart (3B)', 'Good · about 1 min · 2.4 GB', st.smart],
    ['fast', 'Fast (1.5B)', 'Quick · weakest · 875 MB', st.fast],
  ];
  $('s-llm').innerHTML = rows.map(([k, n, d, ok]) => `<div class="llm-row${ok && cur === k ? ' on' : ''}"><div class="t"><b>${ok && cur === k ? '● ' : ''}${n}</b><span>${d}</span></div>
    ${ok ? (cur === k ? '<span class="muted small">In use</span>' : `<button class="soft-btn" data-use="${k}">Use</button>`) : `<button class="pill-btn" data-get="${k}">Download</button>`}
    ${ok && k === 'big' ? '<button class="ghost-btn" data-del="big">Remove</button>' : ''}</div>`).join('');
  $('s-space').textContent = st.free_gb != null ? `Free space on the phone: ${st.free_gb.toFixed(1)} GB` : '';
  $('s-llm').querySelectorAll('[data-use]').forEach(b => { b.onclick = () => { state.prefs.llm = b.dataset.use; savePrefs(); renderLlmList(); toast('Story AI: ' + LLM_NAME[b.dataset.use]); }; });
  $('s-llm').querySelectorAll('[data-get]').forEach(b => { b.onclick = async () => {
    const k = b.dataset.get;
    if (k === 'big') { await getBigLlm(); renderLlmList(); return; }
    const job = { key: 'llm:' + k, label: (k === 'smart' ? 'Smart' : 'Fast') + ' story AI download', msg: 'Starting', pct: 0, state: 'painting', icon: '⤓' };
    painting.jobs.push(job); renderPainting();
    try { await nativeCall('installLlm', { smart: k === 'smart' }, m => { const n = /(\d+)%/.exec(m); job.msg = 'Downloading'; job.pct = n ? +n[1] : job.pct; renderPainting(); }); toast('Story AI installed'); }
    catch (e) { toast('Download failed: ' + e.message); }
    painting.jobs = painting.jobs.filter(j => j !== job); renderPainting(); engineStatus(true); renderLlmList();
  }; });
  $('s-llm').querySelectorAll('[data-del]').forEach(b => { b.onclick = async () => {
    if (!await confirmBox('Remove the big story AI? This frees about 5.1 GB. You can download it again later.', 'Remove')) return;
    if (NATIVE) NATIVE.deleteBigLlm();
    if (state.prefs.llm === 'big') { state.prefs.llm = 'best'; savePrefs(); }
    engineStatus(true); renderLlmList(); toast('Big story AI removed');
  }; });
}
function saveSettings() {
  const st = engineStatus();
  const neg = $('s-negative').value.trim();
  const q = $('s-quality').value.trim();
  const num = (id, d) => { const v = parseFloat($(id).value); return isNaN(v) ? d : v; };
  state.prefs.pics = {
    negative: neg === (st.default_negative || '') ? null : neg,
    quality: q === (st.default_quality || '') ? '' : q,
    fast_steps: Math.round(num('s-fast-steps', 8)), fast_cfg: num('s-fast-cfg', 1.5),
    use_card: $('s-use-card').checked, steps: Math.round(num('s-steps', 20)), cfg: num('s-cfg', 7), scheduler: $('s-scheduler').value,
    sdxl_steps: Math.round(num('s-sdxl-steps', 6)), sdxl_cfg: num('s-sdxl-cfg', 1), sdxl_scheduler: $('s-sdxl-scheduler').value,
    face: $('s-face').checked, loras_auto: $('s-loras-auto').checked, max_loras: parseInt($('s-max-loras').dataset.value, 10),
    skip_loras: $('s-skip').value.split('\n').map(x => x.trim()).filter(Boolean).join(', '),
    skip_lora_words: $('s-skip-words').value.trim() === (st.default_skip_lora_words || '') ? null : $('s-skip-words').value.trim(),
    auto_engine: $('s-auto-engine').value,
    safety_mode: $('s-safety-mode').value,
    safety_negative: $('s-safety-neg').value.trim() === (st.safety_negative || '') ? null : $('s-safety-neg').value.trim(),
    safety_triggers: $('s-safety-trig').value.trim(), safety_swap: $('s-safety-swap').checked, keep_clothed: $('s-keep-clothed').checked,
    styles: readStyleEditors(),
    framing: (() => {
      const d = st.default_framing || {}, f = { solo: $('s-frame-solo').value.trim(), group: $('s-frame-group').value.trim(), scene: $('s-frame-scene').value.trim() };
      return (f.solo === d.solo && f.group === d.group && f.scene === d.scene) ? null : f;
    })(),
  };
  const sys = $('s-system').value.trim(), op = $('s-opening').value.trim();
  state.prefs.story = {
    system: sys === (st.default_system || '').trim() ? '' : sys,
    opening: op === (st.default_opening || '').trim() ? '' : op,
  };
  savePrefs();
  toast('Settings saved');
  goHome();
}

// ------------------------------------------------------------------ chat menu

function chatMenu() {
  const w = state.world, g = state.game;
  const s = engineStatus();
  actionSheet(g.title, [
    { icon: '👤', label: 'Character sheet', run: openSheet },
    { icon: '🎬', label: 'Storyteller mode', opt: state.prefs.storyteller ? 'On' : 'Off', run: toggleStoryteller },
    { icon: '🧠', label: 'Story AI', opt: LLM_NAME[currentLlm()], run: llmMenu },
    { icon: '🎨', label: 'Picture settings', run: pictureMenu },
    { icon: '#', label: 'Go to turn…', run: jumpToTurn },
    { icon: '⧉', label: 'Save a copy of this story', run: () => { copyGame(g); toast('Copy saved in Stories'); } },
    { icon: '↺', label: 'Restart (new story in this world)', run: async () => { if (await confirmBox('Start this world again? This story stays in your Stories list.', 'Restart')) startGame(w.id); } },
    { icon: '📄', label: 'Download as PDF', run: printPdf },
    { icon: '⧉', label: 'Copy the whole story', run: () => copyText(storyText()) },
    { icon: '✎', label: isExample(w.id) ? 'Edit a copy of this world' : 'Edit this world', run: () => openEditor(w.id) },
    { icon: '⚙️', label: 'Settings (story AI, prompts, LoRAs)', run: openSettings },
    { icon: '🖌', label: 'Open Easel', run: () => NATIVE && NATIVE.openEasel() },
  ]);
}

function llmMenu() {
  const s = engineStatus(true), cur = currentLlm();
  const item = (k, label, note, ok) => ok
    ? { icon: cur === k ? '●' : '○', label: `${label} · ${note}`, run: () => { state.prefs.llm = k; savePrefs(); toast('Story AI: ' + LLM_NAME[k]); } }
    : null;
  actionSheet('Story AI (writes the story)', [
    item('big', 'Big (7B)', 'best stories, 1–3 min a turn', s.big),
    item('smart', 'Smart (3B)', 'good, about 1 min', s.smart),
    item('fast', 'Fast (1.5B)', 'quick, weakest', s.fast),
    !s.big && { icon: '⤓', label: 'Get the big story AI (5.1 GB)', run: getBigLlm },
    !s.smart && { icon: '⤓', label: 'Get the smart story AI (2.4 GB)', run: async () => { toast('Downloading the smart story AI…'); try { await nativeCall('installLlm', { smart: true }); engineStatus(true); toast('Smart story AI installed'); } catch (e) { toast('Download failed: ' + e.message); } } },
  ]);
}

function pictureMenu() {
  const w = state.world;
  const lab = (arr, v) => (arr.find(x => x[0] === v) || arr[0])[1];
  actionSheet('Pictures for this world', [
    { icon: '🖼', label: 'When to paint', opt: lab(ILLUSTRATE, w.illustrate), run: () => pick('When to paint', ILLUSTRATE, w.illustrate, v => updateWorld(w.id, { illustrate: v })) },
    { icon: '🎨', label: 'Art style', opt: lab(STYLES, w.style), run: () => pick('Art style (new pictures)', STYLES, w.style, v => updateWorld(w.id, { style: v, model: '' })) },
    { icon: '▭', label: 'Shape', opt: lab(SHAPES, w.shape), run: () => pick('Picture shape', SHAPES, w.shape, v => updateWorld(w.id, { shape: v })) },
    { icon: '🧠', label: 'Picture model', opt: w.imageModel || (w.model ? w.model + ' (auto)' : 'Auto'), run: () => {
      const names = engineStatus(true).model_names || [];
      const xl = engineStatus().sdxl_models || [];
      pick('Picture model', [['', 'Auto (see Settings: Auto picture engine)'], ...names.map(n => [n, xl.includes(n) ? n + ' · SDXL (slower, 1024 px, no LoRAs)' : n])], w.imageModel, v => updateWorld(w.id, { imageModel: v, model: '' }));
    } },
    { icon: '⚡', label: 'Fast pictures', opt: w.fast !== false ? 'On' : 'Off', run: () => { updateWorld(w.id, { fast: w.fast === false }); pictureMenu(); } },
    { icon: '🙂', label: 'Fix faces', opt: w.face !== false ? 'On' : 'Off', run: () => { updateWorld(w.id, { face: w.face === false }); pictureMenu(); } },
    { icon: '✎', label: 'Extra style words', opt: w.extra || 'none', run: async () => { const v = await askText('Extra style words for every picture (Custom style uses only these)', w.extra); if (v != null) updateWorld(w.id, { extra: v.trim() }); } },
    { icon: '⊘', label: 'Leave out of pictures', opt: w.negative || 'none', run: async () => { const v = await askText('Things to keep out of every picture', w.negative); if (v != null) updateWorld(w.id, { negative: v.trim() }); } },
  ]);
}
function pick(title, items, value, fn) {
  actionSheet(title, items.map(([v, l]) => ({ icon: v === value ? '●' : '○', label: l, run: () => { fn(v); renderChat(); } })));
}

function toggleStoryteller() {
  state.prefs.storyteller = !state.prefs.storyteller; savePrefs();
  toast(state.prefs.storyteller ? 'Storyteller mode on: secrets shown, you can direct the story' : 'Storyteller mode off');
  renderChat();
}

async function jumpToTurn() {
  const n = parseInt(await askText(`Go to turn (1–${state.game.turns.length})`, ''), 10);
  const t = state.game.turns[n - 1]; if (!t) return;
  const el = $('turn-' + t.id); if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function storyText() {
  const g = state.game;
  return `${g.title}\n\n` + g.turns.map(t => { const v = cur(t); return (t.action ? `> ${t.action}\n\n` : '') + (v ? v.narrative : ''); }).join('\n\n');
}
function printPdf() {
  const g = state.game, w = state.world;
  const body = g.turns.map(t => {
    const v = cur(t); if (!v) return '';
    return `${t.action ? `<p class="a">&gt; ${esc(t.action)}</p>` : ''}${v.pic && v.pic.file ? `<img src="${picUrl(v.pic.file)}">` : ''}${paras(v.narrative)}`;
  }).join('<hr>');
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><style>
    body{font-family:Georgia,serif;color:#222;margin:28px;line-height:1.55;font-size:12pt}
    h1{color:#93661c;margin:0 0 4px} .m{color:#777;font-family:sans-serif;font-size:10pt;margin-bottom:18px}
    img{width:100%;border-radius:8px;margin:8px 0;page-break-inside:avoid} .a{color:#3c6a8a;font-weight:bold;font-family:sans-serif}
    hr{border:none;border-top:1px solid #ddd;margin:18px 0}</style></head><body>
    <h1>${esc(g.title)}</h1><div class="m">${esc(w.title)} · You play ${esc(w.hero)} · Easel Stories</div>${body}</body></html>`;
  if (NATIVE) NATIVE.printStory(g.title, html); else toast('PDF only works on the phone');
}
function copyText(text) {
  const ok = () => toast('Copied');
  const fb = () => { const ta = document.createElement('textarea'); ta.value = text; document.body.appendChild(ta); ta.select(); try { document.execCommand('copy'); ok(); } catch (e) { toast('Could not copy'); } ta.remove(); };
  if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(ok, fb); else fb();
}

// ------------------------------------------------------------------ wiring

document.addEventListener('DOMContentLoaded', () => {
  document.querySelectorAll('.nav-btn').forEach(b => { b.onclick = () => goHome(b.dataset.tab); });
  document.querySelectorAll('.seg-btn').forEach(b => { b.onclick = () => { state.seg = b.dataset.seg; renderWorlds(); }; });
  $('fab').onclick = () => state.tab === 'stories' ? goHome('worlds') : openEditor(null);
  $('import-btn').onclick = importMenu;
  $('world-sheet').onclick = e => { if (e.target.id === 'world-sheet') $('world-sheet').classList.add('hidden'); };
  $('action-sheet').onclick = e => { if (e.target.id === 'action-sheet') $('action-sheet').classList.add('hidden'); };
  $('as-cancel').onclick = () => $('action-sheet').classList.add('hidden');

  $('editor-back').onclick = () => goHome();
  $('settings-btn').onclick = openSettings;
  $('settings-back').onclick = () => goHome();
  $('settings-save').onclick = saveSettings;
  $('s-use-card').onchange = () => $('s-manual').classList.toggle('hidden', $('s-use-card').checked);
  $('s-neg-reset').onclick = () => { $('s-negative').value = engineStatus().default_negative || ''; };
  document.querySelectorAll('[data-reset="s-skip-words"]').forEach(b => { b.onclick = () => { $('s-skip-words').value = engineStatus().default_skip_lora_words || ''; }; });
  $('s-frame-reset').onclick = () => { const d = engineStatus().default_framing || {}; $('s-frame-solo').value = d.solo || ''; $('s-frame-group').value = d.group || ''; $('s-frame-scene').value = d.scene || ''; };
  $('s-styles-reset').onclick = () => renderStyleEditors(null);
  $('s-story-reset').onclick = () => { const st = engineStatus(); $('s-system').value = st.default_system || ''; $('s-opening').value = st.default_opening || ''; };
  $('editor-save').onclick = saveEditor;
  $('f-generate').onclick = generateWorld;

  $('chat-back').onclick = () => goHome('stories');
  $('menu-btn').onclick = chatMenu;
  $('sheet-btn').onclick = openSheet;
  $('chat-titles').onclick = openSheet;
  $('sheet-close').onclick = closeSheet;
  $('sheet-backdrop').onclick = closeSheet;
  $('director-btn').onclick = toggleStoryteller;
  $('send-btn').onclick = send;
  const ai = $('action-input');
  ai.addEventListener('input', () => autoGrow(ai));
  ai.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } });
  $('viewer-close').onclick = () => $('viewer').classList.add('hidden');

  goHome(allGames().length ? 'stories' : 'worlds');
});
