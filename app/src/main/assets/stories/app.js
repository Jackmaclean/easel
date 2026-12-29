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
  prefs: Object.assign({ storyteller: false, llm: 'best', living: true, livingStrength: 1 }, store.get('es2-prefs', {})),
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
// Character pictures (world.castPics = { name or '__hero': { file, creature } }): the picture for a scene's focus
function castPicFor(w, focus) {
  const cps = (w && w.castPics) || {};
  const f = String(focus || '').trim().toLowerCase();
  if (!f || f === 'scene') return null;
  if (f === 'hero' || f === 'you' || (w.hero && f === String(w.hero).toLowerCase())) return cps.__hero || null;
  const k = Object.keys(cps).find(n => n !== '__hero' && (n.toLowerCase() === f || f.includes(n.toLowerCase()) || n.toLowerCase().includes(f)));
  return k ? cps[k] : null;
}
const evolving = {};
async function evolveCast(g, w, key, name, was, now, nativeWorld) {
  const all = Object.assign({}, w.castPics || {}, g.castPics || {});
  const k = key === '__hero' ? '__hero' : Object.keys(all).find(n => n !== '__hero' && n.toLowerCase() === String(key).toLowerCase());
  const cp = k && all[k];
  if (!cp || !cp.file || !now || String(was || '').trim() === String(now).trim()) return;
  const lock = g.id + '|' + k;
  if (evolving[lock]) return;
  evolving[lock] = true;
  toast(`${name} changed. Updating the character picture (a few minutes).`);
  try {
    const r = await paintJob({ world: nativeWorld, tags: now, focus: name, turn: 0, redo: true, file: `castv_${g.id}_${uid()}`,
      init_file: cp.file, init_strength: 0.6, keep_shape: true, edit_strength: 0.7,
      edit: `The character changed. Before: ${was || 'not described'}. Now: ${now}. Change only what is different and keep the same person.` },
      () => {}, `${name}: new look`);
    const live = state.game && state.game.id === g.id ? state.game : g;
    live.castPics = Object.assign({}, live.castPics || {}, { [k]: { file: r.file, creature: !!cp.creature, from: cp.from || cp.file } });
    saveGame(live);
    toast(`${name}'s picture now shows the new look.`);
  } catch (e) { toast(`Could not update ${name}'s picture: ${e.message}`); }
  finally { delete evolving[lock]; }
}
async function pickCastPicFor(w, name, creature, after) {
  try {
    const r = await nativeCall('pickCastPic', {});
    w.castPics = Object.assign({}, w.castPics || {}, { [name]: { file: r.file, creature: !!creature } });
    if (state.worlds.includes(w)) saveWorlds();
    toast('Picture added. Easel cuts it out the first time a scene needs it.');
    if (after) after();
  } catch (e) { if (!/No picture/.test(e.message)) toast('Could not add the picture: ' + e.message); }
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
// 2.29: a long job belongs to the story, not to the screen. Each one leaves a note here (what it is and which story it is for);
// the phone side keeps running it and keeps its result, so a page that opens later can pick it up and finish it.
const pend = {
  all() { return store.get('es2-pend', {}); },
  set(id, m) { const a = pend.all(); a[id] = m; store.set('es2-pend', a); },
  del(id) { const a = pend.all(); if (a[id]) { delete a[id]; store.set('es2-pend', a); } },
};
function nativeCall(kind, payload, onProgress, meta) {
  return new Promise((resolve, reject) => {
    const id = 'j' + (++jobN) + '_' + Date.now() + '_' + Math.random().toString(36).slice(2, 5);
    jobs[id] = { resolve, reject, onProgress };
    if (meta) pend.set(id, Object.assign({ kind }, meta));
    if (!NATIVE) { mock(kind, id, payload); return; }
    if (kind === 'installLlm') NATIVE.installLlm(id, !!payload.smart);
    else if (kind === 'installBigLlm') NATIVE.installBigLlm(id);
    else if (kind === 'importWorld') NATIVE.importWorld(id);
    else if (kind === 'pickCastPic') NATIVE.pickCastPic(id);
    else NATIVE[kind](id, JSON.stringify(payload));
  });
}
window.easelProgress = (id, msg) => { const j = jobs[id]; if (j && j.onProgress) j.onProgress(msg); };
window.easelDone = (id, status, json) => {
  const j = jobs[id]; if (!j) return;
  delete jobs[id];
  let data = {}; try { data = JSON.parse(json); } catch (e) {}
  pend.del(id); if (NATIVE && NATIVE.ack) { try { NATIVE.ack(id); } catch (e) {} }
  status === 'ok' ? j.resolve(data) : j.reject(new Error(data.error || 'Something went wrong'));
};

// Start a job whose whole life is handled by RESUME[meta.type] (progress, done, fail): the same code runs whether the page
// stayed open or was closed and opened again.
function launchJob(kind, payload, meta) {
  const h = RESUME[meta.type];
  nativeCall(kind, payload, m => h.progress && h.progress(meta, m), meta).then(r => safe(() => h.done(meta, r)), e => safe(() => h.fail(meta, e)));
}
function safe(f) { try { f(); } catch (e) { console.error(e); } }
const RESUME = {};
const picJobs = {};   // 2.29: paint jobs picked up after the page was reopened: job id -> promise bookkeeping

// Called when the page opens and every time the screen comes back: finish everything that ran while it was away.
function resync() {
  if (!NATIVE || !NATIVE.pending) return;
  let list = []; try { list = JSON.parse(NATIVE.pending()); } catch (e) { return; }
  const known = new Set(list.map(j => j.id));
  list.forEach(j => {
    if (jobs[j.id]) {                       // this page started it: just bring it up to date
      if (j.status === 'running') { if (j.msg) window.easelProgress(j.id, j.msg); }
      else window.easelDone(j.id, j.status, j.result || '{}');
      return;
    }
    const meta = pend.all()[j.id];
    if (!meta) { if (j.status !== 'running') { try { NATIVE.ack(j.id); } catch (e) {} } return; }
    const h = RESUME[meta.type]; if (!h) { pend.del(j.id); return; }
    if (j.status === 'running') {
      if (h.attach) h.attach(meta, j.id, j.msg);
      else jobs[j.id] = { resolve: r => safe(() => h.done(meta, r)), reject: e => safe(() => h.fail(meta, e)), onProgress: m => h.progress && h.progress(meta, m) };
      if (j.msg && h.progress) h.progress(meta, j.msg);
    } else {
      pend.del(j.id);
      let data = {}; try { data = JSON.parse(j.result || '{}'); } catch (e) {}
      safe(() => j.status === 'ok' ? h.done(meta, data) : h.fail(meta, new Error(data.error || 'Something went wrong')));
      try { NATIVE.ack(j.id); } catch (e) {}
    }
  });
  // notes for jobs the phone no longer knows (the app was closed hard while they ran)
  Object.entries(pend.all()).forEach(([id, meta]) => {
    if (known.has(id) || jobs[id]) return;
    pend.del(id);
    const h = RESUME[meta.type];
    if (h) safe(() => h.fail(meta, new Error('The app was closed while this was running. Try again.')));
  });
}
window.easelResync = resync;
let statusCache = null;
function currentLlm() {
  const s = engineStatus(), p = state.prefs.llm;
  if (s.home && s.home.enabled) return 'home';
  if (p === 'big' && s.big || (p === 'best' && s.big)) return 'big';
  if (p === 'smart' && s.smart) return 'smart';
  if (p === 'fast' && s.fast) return 'fast';
  return s.smart ? 'smart' : s.fast ? 'fast' : s.big ? 'big' : 'none';
}
const LLM_NAME = { home: 'Home server', big: 'Big (7B)', smart: 'Smart (3B)', fast: 'Fast (1.5B)', none: 'none' };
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
      // 1.112: the mock streams too, so the live text can be tested
      if (window.__streamTest) { ['You step', 'You step inside. The bell', 'You step inside. The bell rings once.'].forEach((x, i) => setTimeout(() => easelProgress(id, 'TEXT:' + x), 100 + 300 * i)); }
      setTimeout(() => done({
        narrative: p.opening ? `Rain taps the windows of ${p.world.title}. You stand in the doorway, keys in hand.\n\nBehind the counter, Dylan looks up and smiles too quickly.`
          : `You ${String(p.action).toLowerCase()}. It goes better than you hoped, but not the way you planned.\n\nSomewhere upstairs, a floorboard creaks.`,
        choices: ['Ask Dylan what he is hiding', 'Check the storeroom', 'Make a pot of coffee'],
        result: n % 3 === 2 ? 'FAILURE' : 'SUCCESS', place: n ? 'The café kitchen, evening' : 'The café, a rainy morning',
        secret: 'Dylan has the storeroom key in his pocket.', focus: n % 2 ? 'Dylan' : 'scene',
        picture: 'cozy seaside cafe interior, Dylan behind the counter, rain on windows, warm lamp light',
        new_cast: n === 0 ? { Dylan: 'young man, messy blond hair, overalls' } : {}, changed: n === 1 ? { Dylan: 'young man, messy blond hair, steel plate armor' } : {},
        track: n ? { Money: String(120 - n * 5) } : {}, events: n === 3 ? [1] : [],
      }), window.__streamTest ? 1300 : 0);
    } else if (kind === 'paint') {
      const steps = ['Starting the picture engine', 'Loading revAnimated', 'Painting 1/8', 'Painting 3/8', 'Painting 5/8', 'Painting 8/8', 'Fixing a face', 'Face 4/8'];
      steps.forEach((m, i) => setTimeout(() => easelProgress(id, m), 150 * i));
      if (window.__previewTest) [3, 4].forEach(i => setTimeout(() => easelProgress(id, 'PREVIEW:' + window.__previewTest), 150 * i + 50));
      setTimeout(() => done({ file: 'mock.jpg', model_name: 'Mock', seed: 1, seconds: 2, prompt: 'mock' }), 150 * steps.length + 100);
      if (p.edit) window.__lastEdit = p.edit;
      if (p.keep_shape) window.__evolve = p;
      if (p.scene_edit) window.__sceneEdit = p;
    } else if (kind === 'summarize') done({ summary: 'You took over the café and met Dylan.', memory: '- Dylan has a key' });
    else if (kind === 'worldGen' && (window.__lastGen = p) && p.only) done({ [p.only]: 'New ' + p.only });
    else if (kind === 'worldGen') done({ title: 'The Last Light', firstAction: 'Climb the tower', victory: 'The ships are safe', defeat: 'The lamp dies', premise: p.idea + ' (expanded)', background: 'Long ago...', hero: 'Mara', look: 'old woman, grey braid', objective: 'Find the truth', skills: 'Wits = 6\nStrength = 3', track: 'Health = 10\nOil = 5', characters: 'Edda = young woman, red hair; assistant', events: 'When the lamp goes out -> a ship crashes', writing: 'Moody', style: 'dark' });
    else if (kind === 'keysSave') done({ civitai: !!p.civitai });
    else if (kind === 'homePermission') done({ granted: true });
    else if (kind === 'homeTest') done({ ok: true, model: 'mock-30b', reply: 'Hello! I like slow-burn mystery.', ping_ms: 40, chat_ms: 3000 });
    else if (kind === 'tags') done({ tags: 'a lighthouse on a rocky island, storm, night' });
    else if (kind === 'importWorld') easelDone(id, 'error', JSON.stringify({ error: 'Only on the phone' }));
    else if (kind === 'pickCastPic') done({ file: 'cast_mock.png' });
    else if (kind === 'describe') done({ looks: 'young woman, red braided hair, green eyes, green coat' });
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
  if ($('screen-maker').classList.contains('active')) { goHome('worlds'); return true; }
  if ($('screen-editor').classList.contains('active')) { if (state.fromMaker) { state.fromMaker = false; openMaker(); } else goHome(); return true; }
  if ($('screen-chat').classList.contains('active')) { goHome('stories'); return true; }
  if (state.tab !== 'stories') { goHome('stories'); return true; }
  return false;
};

// ------------------------------------------------------------------ home: status, stories, worlds

async function getBigLlm() {
  const s = engineStatus(true);
  if (s.big) { toast('The big story AI is already installed'); return; }
  if (!await confirmBox('Download the big story AI (unrestricted Qwen 2.5 7B, about 5.5 GB)?\n\nIt writes much better stories and never refuses a scene. Each turn takes about 1–3 minutes. Use Wi-Fi.', 'Download')) return;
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
  box.innerHTML = parts.join('<hr style="border:none;border-top:1px solid #2a3263;margin:10px 0">');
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
  state.fromMaker = false;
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
  state.editCast = Object.assign({}, w.castPics || {});
  renderEditorCast();
  $('f-characters').oninput = renderEditorCast; $('f-hero').oninput = renderEditorCast;
  $('f-gen-msg').textContent = '';
  show('screen-editor');
  $('screen-editor').querySelector('.editor-body').scrollTop = 0;
}

// character pictures in the world editor: one row per character in the list (and the hero)
function renderEditorCast() {
  const box = $('f-castpics'); if (!box) return;
  const names = ['__hero', ...Object.keys(parseCast($('f-characters').value))];
  const ec = state.editCast || {};
  box.innerHTML = names.map(n => {
    const c = ec[n], label = n === '__hero' ? ($('f-hero').value.trim() || 'The hero (you)') : n;
    return `<div class="castrow"><div class="avatar">${c ? `<img src="${picUrl(c.file)}" alt="">` : '👤'}</div><b>${esc(label)}</b>
      <label class="small"><input type="checkbox" data-cre="${esc(n)}" ${c && c.creature ? 'checked' : ''}> creature</label>
      <button class="soft-btn" data-ecpick="${esc(n)}">📷 ${c ? 'Change' : 'Add'}</button>${c ? `<button class="soft-btn" data-ecdel="${esc(n)}">✕</button>` : ''}</div>`;
  }).join('');
  box.querySelectorAll('[data-ecpick]').forEach(b => {
    b.onclick = async () => {
      const n = b.dataset.ecpick;
      try { const r = await nativeCall('pickCastPic', {}); state.editCast[n] = { file: r.file, creature: !!(box.querySelector(`[data-cre="${CSS.escape(n)}"]`) || {}).checked }; renderEditorCast(); }
      catch (e) { if (!/No picture/.test(e.message)) toast('Could not add the picture: ' + e.message); }
    };
  });
  box.querySelectorAll('[data-ecdel]').forEach(b => { b.onclick = () => { delete state.editCast[b.dataset.ecdel]; renderEditorCast(); }; });
  box.querySelectorAll('[data-cre]').forEach(cb => { cb.onchange = () => { const c = state.editCast[cb.dataset.cre]; if (c) c.creature = cb.checked; }; });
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
  d.castPics = Object.assign({}, state.editCast || {});
  if (d.style === 'custom' && !d.extra) { toast('Custom style: write your style words first'); return; }
  if (state.editing) {
    const old = state.worlds.find(x => x.id === state.editing);
    if (old.style !== d.style || old.imageModel !== d.imageModel) d.model = '';
    Object.assign(old, d);
  } else {
    state.worlds.push(Object.assign({ id: 'w' + uid(), seed: Math.floor(Math.random() * 2e9), model: '', emoji: '📖' }, d));
  }
  if (state.fromMaker) makerClear();
  saveWorlds();
  state.seg = 'yours';
  goHome('worlds');
  toast('World saved');
}

// ------------------------------------------------------------------ 2.37 world maker: the easy way
// Four short questions. Only the idea (or a genre) is needed; the story AI fills in the rest. Then every part can be
// changed or written again on its own. The full editor stays for people who want every box.

const GENRES = {
  fantasy: ['🐉 Fantasy', 'Sword = 5\nMagic = 4\nCharm = 5', 'Health = 10\nGold = 10\nInventory = cloak, knife', '🐉'],
  scifi: ['🚀 Sci-fi', 'Tech = 6\nPiloting = 5\nShooting = 4', 'Health = 10\nCredits = 50\nInventory = scanner', '🚀'],
  mystery: ['🔍 Mystery', 'Observation = 7\nCharm = 5\nSneaking = 4', 'Clues = none\nTrust = 3', '🔍'],
  horror: ['👻 Horror', 'Courage = 5\nRunning = 5\nObservation = 6', 'Health = 10\nFear = 0\nInventory = flashlight', '👻'],
  romance: ['💗 Romance', 'Charm = 6\nHumor = 5\nHonesty = 5', 'Closeness = 0\nReputation = 5', '💗'],
  adventure: ['🧭 Adventure', 'Climbing = 6\nFighting = 4\nWits = 6', 'Health = 10\nMoney = 20\nInventory = rope, map', '🧭'],
  survival: ['🔥 Survival', 'Crafting = 5\nHunting = 5\nEndurance = 6', 'Health = 10\nFood = 3\nInventory = knife', '🔥'],
  hero: ['⚡ Superhero', 'Power = 6\nFighting = 5\nStealth = 4', 'Health = 10\nFame = 0', '⚡'],
  history: ['🏰 Historical', 'Riding = 5\nDiplomacy = 6\nFencing = 4', 'Health = 10\nHonor = 5\nCoins = 12', '🏰'],
  modern: ['🏙 Modern life', 'Charm = 6\nWork = 5\nLuck = 4', 'Money = 100\nMood = good', '🏙'],
};
const MOODS = ['Cozy', 'Exciting', 'Dark', 'Funny', 'Romantic', 'Mysterious', 'Epic', 'Sad'];
const IDEAS = ['A lighthouse keeper finds that every ship log ends on the same day: tomorrow.', 'I inherit an inn where each guest comes from a different century.',
  'The last dragon hires me as its lawyer.', 'A mining crew on a frozen moon digs up a door.', 'I wake up as the villain of a story everyone else has read.',
  'A small town votes every year on who gets to remember the truth.', 'I deliver letters between two kingdoms at war, and I have started to read them.', 'A traveling circus hides a school for thieves.',
  'The sea went out one morning and did not come back.', 'I run a repair shop for broken magic items, and today one of them talks.'];
const MAKER_PARTS = [['title', 'Title'], ['premise', 'The world'], ['hero', 'You'], ['background', 'What happened before'], ['objective', 'Your goal'], ['firstAction', 'How it starts'],
  ['characters', 'People'], ['events', 'What can happen'], ['skills', 'Your skills (0 to 10)'], ['track', 'Things to keep count of'], ['victory', 'You win when'], ['defeat', 'You lose when'], ['writing', 'How it is written']];
const emptyMaker = () => ({ genre: '', idea: '', hero: '', look: '', people: [], mood: [], style: '', world: null });
const makerSave = () => store.set('es2-maker', state.maker);
function makerClear() { state.maker = emptyMaker(); state.fromMaker = false; store.del('es2-maker'); }

function openMaker() {
  state.maker = Object.assign(emptyMaker(), state.maker || store.get('es2-maker', null) || {});
  show('screen-maker'); renderMaker(); $('maker-body').scrollTop = 0;
}
function newWorldMenu() {
  actionSheet('New world', [
    { icon: '✨', label: ((state.maker || store.get('es2-maker', null) || {}).world) ? 'Open the world you just made' : 'Easy: a few questions, the AI does the rest', run: openMaker },
    { icon: '📝', label: 'Full editor: fill in every box', run: () => openEditor(null) },
    { icon: '📥', label: 'Bring in a world (paste or file)', run: importMenu },
  ]);
}

function renderMaker() {
  const m = state.maker, box = $('maker-body');
  $('maker-heading').textContent = m.world ? 'Your new world' : 'Make a world';
  if (m.world) return renderMakerWorld();
  const chips = (name, items, on) => `<div class="chips">${items.map(([v, l]) => `<button type="button" class="chip${on(v) ? ' on' : ''}" data-mk="${name}" data-v="${esc(v)}">${esc(l)}</button>`).join('')}</div>`;
  box.innerHTML = `
    <section class="card"><h4><span class="mk-num">1</span>What is it about?</h4>
      ${chips('genre', Object.entries(GENRES).map(([k, g]) => [k, g[0]]), v => m.genre === v)}
      <textarea id="mk-idea" rows="4" style="margin-top:10px" placeholder="Your idea in your own words. One sentence is enough.">${esc(m.idea)}</textarea>
      <button class="soft-btn" id="mk-dice">🎲 Give me an idea</button></section>
    <section class="card"><h4><span class="mk-num">2</span>Who are you?</h4>
      <p class="muted small">Leave this empty and the AI makes someone.</p>
      <input type="text" id="mk-hero" maxlength="80" placeholder="Name" value="${esc(m.hero)}">
      <textarea id="mk-look" rows="2" placeholder="Looks: age, hair, clothes">${esc(m.look)}</textarea></section>
    <section class="card"><h4><span class="mk-num">3</span>Who else is there?</h4>
      <p class="muted small">Optional. The AI adds more people if you name fewer than three.</p>
      ${m.people.map((p, i) => `<div class="mk-person"><div><input type="text" data-pn="${i}" maxlength="60" placeholder="Name" value="${esc(p.name)}"><textarea data-pa="${i}" rows="2" placeholder="Looks, and who they are to you">${esc(p.about)}</textarea></div><button class="icon-btn" data-pdel="${i}">✕</button></div>`).join('')}
      <button class="soft-btn" id="mk-add">+ Add a person</button></section>
    <section class="card"><h4><span class="mk-num">4</span>How should it feel and look?</h4>
      <label>Mood (pick any)</label>${chips('mood', MOODS.map(x => [x, x]), v => m.mood.includes(v))}
      <label>Pictures</label>${chips('style', [['', 'AI chooses'], ...STYLES.filter(s => s[0] !== 'custom')], v => m.style === v)}</section>
    <button class="pill-btn mk-big" id="mk-build" ${state.makerBusy ? 'disabled' : ''}>${state.makerBusy ? 'Building your world…' : '✨ Build my world'}</button>
    <p id="mk-msg" class="muted small">${esc(state.makerMsg || '')}</p>`;
  const bind = (id, f) => { $(id).oninput = () => { m[f] = $(id).value; makerSave(); }; };
  bind('mk-idea', 'idea'); bind('mk-hero', 'hero'); bind('mk-look', 'look');
  const redraw = () => { const y = box.scrollTop; makerSave(); renderMaker(); box.scrollTop = y; };
  box.querySelectorAll('[data-mk]').forEach(b => { b.onclick = () => {
    const k = b.dataset.mk, v = b.dataset.v;
    if (k === 'mood') m.mood = m.mood.includes(v) ? m.mood.filter(x => x !== v) : [...m.mood, v]; else m[k] = k === 'genre' && m[k] === v ? '' : v;
    redraw(); }; });
  box.querySelectorAll('[data-pn]').forEach(e => { e.oninput = () => { m.people[+e.dataset.pn].name = e.value; makerSave(); }; });
  box.querySelectorAll('[data-pa]').forEach(e => { e.oninput = () => { m.people[+e.dataset.pa].about = e.value; makerSave(); }; });
  box.querySelectorAll('[data-pdel]').forEach(b => { b.onclick = () => { m.people.splice(+b.dataset.pdel, 1); redraw(); }; });
  $('mk-add').onclick = () => { m.people.push({ name: '', about: '' }); redraw(); };
  $('mk-dice').onclick = async () => {
    if (m.idea.trim() && !IDEAS.includes(m.idea) && !await confirmBox('Replace what you wrote with a new idea?', 'Replace')) return;
    m.idea = IDEAS.filter(x => x !== m.idea)[Math.floor(Math.random() * (IDEAS.length - 1))]; redraw(); };
  $('mk-build').onclick = buildMakerWorld;
}

const makerPeople = m => m.people.filter(p => p.name.trim() || p.about.trim()).map((p, i) => ({ name: (p.name.trim() || 'Stranger ' + (i + 1)).replace(/=/g, ' '), about: p.about.trim().replace(/\s*\n\s*/g, ', ') }));
const makerRequest = m => ({ title: '', idea: m.idea.trim(), genre: m.genre ? GENRES[m.genre][0].replace(/^\S+ /, '') : '', mood: m.mood.join(', '), hero: m.hero.trim(), look: m.look.trim(),
  people: makerPeople(m).map(p => p.name + (p.about ? ' = ' + p.about : '')).join('\n'), llm: state.prefs.llm });

// What the user wrote always wins over what the AI wrote. Works without any AI answer too (r = {}).
function makerWorld(m, r) {
  const g = GENRES[m.genre] || GENRES.adventure, idea = m.idea.trim(), gname = m.genre ? g[0].replace(/^\S+ /, '') : '';
  const people = makerPeople(m), ai = String(r.characters || '').split('\n').filter(l => l.includes('='));
  const nameOf = l => l.split('=')[0].trim().toLowerCase();
  // the AI may add to a person, but what the user wrote about them is never lost
  const LOOKS = /\b(hair|haired|eyes|beard|bald|tall|short|old|young|years?|man|woman|boy|girl|wear\w*|coat|dress|scales|fur|blond\w*|\d+)\b/i;
  const lines = people.map(p => {
    const l = ai.find(x => nameOf(x) === p.name.toLowerCase());
    if (!l) return `${p.name} = ${p.about || 'a person in this story'}`;
    const rest = l.slice(l.indexOf('=') + 1).trim(), words = p.about.toLowerCase().match(/[a-zà-ž]{4,}/g) || [];
    if (!p.about || (words.length && words.every(x => rest.toLowerCase().includes(x)))) return l;
    const [look, ...role] = rest.split(';').map(x => x.trim());
    return LOOKS.test(p.about) ? `${p.name} = ${p.about}, ${look}${role.length ? '; ' + role.join('; ') : ''}` : `${p.name} = ${look}; ${[p.about, ...role].join('; ')}`;
  });
  ai.forEach(l => { if (lines.length < Math.max(3, people.length) && !lines.some(x => nameOf(x) === nameOf(l)) && nameOf(l) !== (m.hero.trim() || r.hero || '').toLowerCase()) lines.push(l); });
  const words = idea.replace(/[.!?].*$/s, '').split(/\s+/).slice(0, 5).join(' ');
  return defaults({
    title: (r.title || words || gname + ' story').slice(0, 120), premise: r.premise || [gname && gname + ' story.', idea].filter(Boolean).join(' '),
    background: r.background || '', objective: r.objective || '', firstAction: r.firstAction || '',
    hero: m.hero.trim() || r.hero || 'you', look: m.look.trim() || r.look || '',
    skills: r.skills || g[1], track: r.track || g[2], characters: lines.join('\n'), events: r.events || '', victory: r.victory || '', defeat: r.defeat || '',
    writing: [m.mood.join(', '), r.writing].filter(Boolean).join('. '), style: m.style || r.style || 'painted', emoji: g[3],
  });
}

async function buildMakerWorld() {
  const m = state.maker; if (state.makerBusy) return;
  if (!m.idea.trim() && !m.genre) { toast('Pick a genre or write an idea first'); return; }
  if (!engineStatus().llm) {
    m.world = makerWorld(m, {}); makerSave(); renderMaker();
    toast('No story AI found: only your own words are used'); return;
  }
  state.makerBusy = true; state.makerMsg = 'The story AI is writing your world. This can take a few minutes. You can leave this screen; it keeps going.'; renderMaker();
  try { m.world = makerWorld(m, await nativeCall('worldGen', makerRequest(m))); state.makerMsg = ''; if (!$('screen-maker').classList.contains('active')) toast('Your new world is ready. Tap + in Worlds'); }
  catch (e) { state.makerMsg = 'It did not work: ' + e.message + ' Your answers are kept. Try again.'; }
  state.makerBusy = false;
  if (state.maker === m) { makerSave(); if ($('screen-maker').classList.contains('active')) { renderMaker(); if (m.world) $('maker-body').scrollTop = 0; } }
}

function renderMakerWorld() {
  const m = state.maker, w = m.world, box = $('maker-body'), text = k => k === 'hero' ? [w.hero === 'you' ? '' : w.hero, w.look].filter(Boolean).join(': ') : w[k];
  box.innerHTML = `<p class="muted small">Tap ✎ to change a part, or 🔄 to let the AI write only that part again.</p>` +
    MAKER_PARTS.map(([k, l]) => `<div class="mk-part${state.makerPart === k ? ' busy' : ''}"><header><b>${esc(l)}</b><button data-ed="${k}" aria-label="Change">✎</button>${k === 'title' ? '' : `<button data-re="${k}" aria-label="Write again">🔄</button>`}</header><p>${esc(text(k)) || '<span class="muted">(empty)</span>'}</p></div>`).join('') +
    `<section class="card"><label>Pictures</label><div id="mk-style" class="chips"></div></section>
    <button class="pill-btn mk-big" id="mk-play">▶ Save and play</button>
    <div class="mk-row"><button class="soft-btn" id="mk-save">Save</button><button class="ghost-btn" id="mk-full">All details</button><button class="ghost-btn" id="mk-again">‹ My answers</button></div>`;
  chipRow('mk-style', STYLES.filter(s => s[0] !== 'custom'), w.style);
  $('mk-style').addEventListener('click', () => { w.style = $('mk-style').dataset.value; makerSave(); });
  box.querySelectorAll('[data-ed]').forEach(b => { b.onclick = async () => {
    const k = b.dataset.ed, l = MAKER_PARTS.find(p => p[0] === k)[1];
    if (k === 'hero') {
      const n = await askText('Your name', w.hero === 'you' ? '' : w.hero); if (n == null) return;
      const lk = await askText('Your looks: age, hair, clothes', w.look); w.hero = n.trim() || 'you'; if (lk != null) w.look = lk.trim();
    } else {
      const hint = { characters: ' (one per line: Name = looks; who they are)', skills: ' (one per line: Skill = number)', track: ' (one per line: Thing = value)', events: ' (one per line: When this -> then that)' }[k] || '';
      const v = await askText(l + hint, w[k]); if (v == null) return; w[k] = v.trim();
    }
    makerSave(); makerRedraw(); }; });
  box.querySelectorAll('[data-re]').forEach(b => { b.onclick = () => redoMakerPart(b.dataset.re); });
  $('mk-again').onclick = async () => { if (!await confirmBox('Go back to your answers? This world is thrown away unless you save it first.', 'Go back')) return; m.world = null; makerSave(); renderMaker(); };
  $('mk-save').onclick = () => { makerStore(); state.seg = 'yours'; goHome('worlds'); toast('World saved'); };
  $('mk-play').onclick = () => { const id = makerStore(); state.seg = 'yours'; startGame(id); };
  $('mk-full').onclick = () => { openEditor(null, clone(w)); state.fromMaker = true; };
}
function makerRedraw() { if (!$('screen-maker').classList.contains('active')) return; const y = $('maker-body').scrollTop; renderMaker(); $('maker-body').scrollTop = y; }

async function redoMakerPart(k) {
  const m = state.maker, w = m.world; if (state.makerPart) { toast('One part at a time, please'); return; }
  if (!engineStatus().llm) { toast('The story AI is not available now'); return; }
  state.makerPart = k; makerRedraw();
  try {
    const now = {}; MAKER_PARTS.forEach(([f]) => { if (f !== k) now[f] = w[f]; }); if (k !== 'hero') now.look = w.look;
    const r = await nativeCall('worldGen', Object.assign(makerRequest(m), { only: k, now }));
    if (k === 'hero') { if (r.hero) w.hero = r.hero; if (r.look) w.look = r.look; if (!r.hero && !r.look) throw new Error('the AI gave no answer for this part.'); }
    else if (r[k]) w[k] = r[k]; else throw new Error('the AI gave no answer for this part.');
    if (state.maker === m) makerSave();
  } catch (e) { toast('It did not work: ' + e.message); }
  state.makerPart = null; makerRedraw();
}
function makerStore() {
  const w = clone(state.maker.world), id = 'w' + uid();
  w.description = w.premise.slice(0, 150) + (w.premise.length > 150 ? '…' : '');
  state.worlds.push(Object.assign(w, { id, seed: Math.floor(Math.random() * 2e9), model: '' }));
  saveWorlds(); makerClear(); return id;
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
    cast: st.cast || {}, characters: w.characters || '', style: w.style, extra_style: w.extra, negative: w.negative || '', shape: w.shape, fast: w.fast !== false,
    face: w.face !== false, seed: w.seed || 4242, model: w.model || '', image_model: w.imageModel || '', lock_loras: w.lockLoras || null, easel_style: w.easelStyle || '',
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

// 2.29: the story as it is now: the open one, else the saved one. Results always land here, so a closed screen loses nothing.
const gameById = id => (state.game && state.game.id === id) ? state.game : loadGame(id);
const liveText = new Map();     // turn id -> text written so far (memory only)
const turnVisible = gameId => state.game && state.game.id === gameId && $('screen-chat').classList.contains('active');

function openGame(id) {
  const g0 = loadGame(id); if (!g0) return;
  state.game = g0; state.world = findWorld(g0.worldId);
  if (!state.world) { toast('This story’s world is gone'); return; }
  resync();                                   // finish anything that ran while this screen was away
  const g2 = loadGame(id) || g0;               // resync may have saved results into the story
  state.game = g2;
  // a turn marked "writing" with no job behind it (the app was closed hard): say so, so “Try again” works
  const running = new Set(Object.values(pend.all()).filter(m => m.type === 'turn').map(m => m.turnId));
  let changed = false;
  g2.turns.forEach(t => { if (t.status === 'writing' && !running.has(t.id)) { t.status = 'error'; t.error = 'The app was closed while this turn was being written.'; delete t.live; changed = true; } });
  if (changed) saveGame(g2);
  const writing = g2.turns.find(t => t.status === 'writing');
  setBusy(!!writing, 'The storyteller is writing');
  show('screen-chat');
  renderChat();
  const g = g2;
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
  saveGame(g);          // 2.29: the turn is saved as "writing" at once, so it is there when the story is opened again
  renderChat();
  // 1.112: 8 turns of history and the story memory; the text shows while it is written (home server)
  launchJob('turn', {
    world: worldForNative(before), state: { cast: before.cast, track: before.track, hero_look: before.heroLook, place: before.place },
    summary: g.summary, memory: g.memory || '', history: history.slice(-8), action, note, opening, llm: state.prefs.llm,
    story_settings: state.prefs.story || {},
  }, { type: 'turn', gameId: g.id, worldId: g.worldId, turnId: turn.id, regen: !!regenTurnId, opening, before, started: Date.now() });
}

// 2.29: what happens when a turn comes back, with the screen open or not. It always works on the saved story.
RESUME.turn = {
  progress(meta, msg) {
    if (typeof msg === 'string' && msg.startsWith('TEXT:')) {
      liveText.set(meta.turnId, msg.slice(5));
      if (turnVisible(meta.gameId)) { const t = state.game.turns.find(x => x.id === meta.turnId); if (t && t.status === 'writing') { t.live = msg.slice(5); showLive(t); } }
    }
  },
  done(meta, r) { finishTurn(meta, r, null); },
  fail(meta, e) { finishTurn(meta, null, e); },
};

function finishTurn(meta, r, err) {
  liveText.delete(meta.turnId);
  const g = gameById(meta.gameId); if (!g) return;                       // the story was deleted meanwhile
  const turn = g.turns.find(t => t.id === meta.turnId); if (!turn) return;
  const open = state.game && state.game.id === g.id;
  delete turn.live;
  if (err) {
    turn.status = 'error'; turn.error = err.message;
  } else {
    const prevWorld = state.world;
    state.world = findWorld(g.worldId) || prevWorld;
    try { applyTurn(g, turn, r, meta); }
    catch (e) { console.error(e); turn.status = 'error'; turn.error = 'Could not read the turn: ' + e.message; }
    finally { if (!open) state.world = prevWorld; }
  }
  saveGame(g);
  if (open) { setBusy(false); if ($('screen-chat').classList.contains('active')) renderChat(); }
  else if (!err) toast('A story turn finished: ' + (g.title || 'your story'));
  if ($('screen-home').classList.contains('active') && state.tab === 'stories') renderStories();
}

function applyTurn(g, turn, r, meta) {
  const opening = meta.opening, regenTurnId = meta.regen ? turn.id : null, before = meta.before;
  const idx = g.turns.indexOf(turn);
  {
    if (r.by && r.by.indexOf('not detected') >= 0) toast('Home server not detected. The story AI on the phone wrote this turn.');
    else if (r.by && r.by.indexOf('too busy') >= 0) toast('The home server is too busy. The story AI on the phone wrote this turn.');
    const st = clone(before);
    const changes = [];
    if (r.fact_fix) changes.push('Rewritten to keep a fact: ' + r.fact_fix);
    // 1.93: a turn not written by the home server says so on the turn itself (a toast is easy to miss)
    if (r.by && r.by !== 'home server') changes.push('⚠ Home server not reached: written by ' + r.by.replace(/^phone/, 'the big phone story AI'));
    for (const [k, v] of Object.entries(r.new_cast || {})) if (!st.cast[k]) { st.cast[k] = v; changes.push('New: ' + k); }
    const evolve = [];
    for (const [k, v] of Object.entries(r.changed || {})) {
      if (approvedLook(g, /^hero$/i.test(k) || k.toLowerCase() === String(state.world.hero).toLowerCase() ? '__hero' : k)) continue;   // 2.33: an approved look stays
      if (/^hero$/i.test(k) || k.toLowerCase() === String(state.world.hero).toLowerCase()) { if (st.heroLook) changes.push('Your look changed'); evolve.push(['__hero', state.world.hero || 'You', st.heroLook, v]); st.heroLook = v; }
      else { evolve.push([k, k, st.cast[k], v]); st.cast[k] = v; changes.push(k + ' looks different'); }
    }
    // 1.61: a character with their own picture keeps up with the story (this story only; the world's picture stays as it is)
    if (picSettings().cast_evolve !== false) evolve.forEach(([key, name, was, now]) => evolveCast(g, state.world, key, name, was, now, worldForNative(st)));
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
  }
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
// 1.112: live text of a turn being written: only that turn's element is redrawn
function showLive(t) {
  const el = document.getElementById("turn-" + t.id);
  if (!el) { renderChat(); return; }
  const box = el.querySelector('.story-card.live .text');
  if (box) { box.innerHTML = paras(t.live) + '<span class="caret"></span>'; }
  else { const i = state.game.turns.indexOf(t); const n = turnEl(t, i, i === state.game.turns.length - 1); el.replaceWith(n); }
  const feed = $('feed'); if (feed && feed.scrollHeight - feed.scrollTop - feed.clientHeight < 260) feed.scrollTop = feed.scrollHeight;
}

function maybeSummarize(g) {
  const n = g.turns.filter(t => cur(t)).length;
  // 1.112: with the home server the summary (and the story memory) runs every 4 turns from turn 6
  const home = !!(statusCache && statusCache.home && statusCache.home.enabled);
  if (home ? (n < 6 || (n - 6) % 4 !== 0) : (n < 8 || (n - 8) % 6 !== 0)) return;
  const upto = home ? n - 2 : n - 4;
  const turns = g.turns.slice(g.summaryUpTo || 0, upto).map(t => ({ action: t.action || '', narrative: (cur(t) || {}).narrative || '' }));
  if (!turns.length) return;
  const meta = { type: 'summary', gameId: g.id, upto };
  state.summaryJob = nativeCall('summarize', { summary: g.summary || '', memory: g.memory || '', turns, llm: state.prefs.llm }, null, meta)
    .then(r => RESUME.summary.done(meta, r)).catch(() => {}).finally(() => { state.summaryJob = null; });
}
RESUME.summary = {
  done(meta, r) {
    const g = gameById(meta.gameId); if (!g) return;
    g.summary = r.summary; g.summaryUpTo = meta.upto;
    if (typeof r.memory === 'string' && r.memory.trim()) g.memory = r.memory.trim();
    saveGame(g);
  },
  fail() {},
};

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
const painting = { jobs: [] };
const livePreview = new Map();   // 2.1: paint key -> live picture (data URL), memory only   // {key, label, msg, pct, state: 'waiting'|'painting'}

// One percentage for the whole job: start 2%, model load 8%, painting 10-90%, face fix 90-100%.
function progressPct(msg) {
  const m = /(\d+)\s*\/\s*(\d+)/.exec(msg || '');
  const frac = m ? Math.min(1, +m[1] / Math.max(1, +m[2])) : 0;
  if (/^Face/i.test(msg)) return Math.round(90 + 10 * frac);
  if (/Fixing a face/i.test(msg)) return 90;
  // 1.92: the scene is 10-60 %, the pass for each person 60-88 %, faces 90-100 %
  if (/\(person \d+ of \d+\)/i.test(msg)) { const q = /person (\d+) of (\d+)/i.exec(msg); return Math.round(60 + 28 * (q[1] - 1) / Math.max(1, +q[2])); }
  if (/^Person/i.test(msg)) return Math.round(60 + 28 * frac / 2);
  if (/^Painting/i.test(msg)) return Math.round(10 + 50 * frac);
  if (/\(part \d+ of \d+\)/i.test(msg)) { const q = /part (\d+) of (\d+)/i.exec(msg); return Math.round(100 * (q[1] - 1) / Math.max(1, +q[2])); }
  if (/people came out/i.test(msg)) return 10;
  if (/Loading/i.test(msg)) return 8;
  if (/Starting/i.test(msg)) return 3;
  return 1;
}
function friendlyMsg(msg) {
  if (/^Person|\(person \d+ of \d+\)/i.test(msg)) { const m = /person (\d+) of (\d+)/i.exec(msg); return m ? `Painting each person (${m[1]} of ${m[2]})` : 'Painting each person'; }
  if (/\(part \d+ of \d+\)|^Detail/i.test(msg)) { const m = /part (\d+) of (\d+)/i.exec(msg); return m ? `Adding detail (${m[1]} of ${m[2]})` : 'Adding detail'; }
  if (/people came out/i.test(msg)) return 'A person was missing. Painting again';
  if (/^Painting/i.test(msg)) return 'Painting';
  if (/^Face|Fixing a face/i.test(msg)) return 'Fixing faces';
  if (/Loading/i.test(msg)) return msg.replace(/^Loading /, 'Loading model ');
  if (/Starting/i.test(msg)) return 'Starting';
  if (/Downloading/i.test(msg)) return 'Downloading';
  return msg || 'Painting';
}
function jobFor(key) { return painting.jobs.find(j => j.key === key); }

const PIC_DEFAULTS = { cast_blend_mode: 'edges', same_place: true, same_place_strength: 0.7, sdxl_face: false, cast_insert: true, cast_blend: 0.3, auto_engine: 'sdxl', sdxl_steps: 6, sdxl_cfg: 1, sdxl_scheduler: 'lcm', speed_lora: true, group_pose: true, people_check: true, max_people: 4, face_max: 3, check_edits: true, detail_every: false, detail_strength: 0.3, style_guide_steps: 2, style_guide: 2, styles: null, framing: null, skip_lora_words: null, quality: '', negative: null, fast_steps: 8, fast_cfg: 1.5, use_card: true, steps: 20, cfg: 7, scheduler: 'dpm_karras', face: true, loras_auto: true, lock_loras: true, max_loras: 2, skip_loras: '', safety_mode: 'explicit', safety_negative: null, safety_triggers: '', safety_swap: true, keep_clothed: false };
function migrate155() {
  // 1.55: no automatic clothing words; a one-time reset of the old default (the choice stays editable in Settings)
  const pp = state.prefs.pics;
  if (pp && !pp.v155) { pp.v155 = true; pp.keep_clothed = false; savePrefs(); }
}
function picSettings() {
  migrate155();
  const p = Object.assign({}, PIC_DEFAULTS, state.prefs.pics || {});
  const out = Object.assign({}, p);
  if (p.negative == null) delete out.negative;          // engine default
  ['styles', 'framing', 'skip_lora_words', 'safety_negative'].forEach(k => { if (p[k] == null) delete out[k]; });
  if (!p.quality) delete out.quality;
  return out;
}
function paintJob(payload, onMsg, label, key, meta) {
  payload.settings = picSettings();
  key = key || payload.file;
  const job = { key, label: label || 'Picture', msg: 'Waiting', pct: 0, state: 'waiting' };
  painting.jobs.push(job);
  renderPainting();
  const run = () => {
    job.state = 'painting'; job.msg = 'Starting'; job.pct = 1; renderPainting();
    if (onMsg) onMsg('Starting', 1);
    return nativeCall('paint', payload, paintProgress(job, key, onMsg), meta ? Object.assign({ type: 'paint', key, label: job.label }, meta) : null);
  };
  const p = paintChain.then(run, run);
  paintChain = p.catch(() => {});
  const done = () => { livePreview.delete(key); painting.jobs = painting.jobs.filter(j => j !== job); renderPainting(); refreshPaintTargets(key); };
  // 2.29: the result is applied here (same code as for a picture finished while the screen was closed)
  if (meta) { p.then(r => safe(() => applyPaint(meta, r)), e => safe(() => failPaint(meta, e))); }
  p.then(done, done);
  return p;
}
function paintProgress(job, key, onMsg) {
  return msg => {
    // 2.1: a live picture while it paints (kept in memory only, never saved in the story)
    if (typeof msg === 'string' && msg.startsWith('PREVIEW:')) {
      job.preview = 'data:image/jpeg;base64,' + msg.slice(8);
      livePreview.set(key, job.preview);
      renderPainting();
      if (onMsg) onMsg(job.msg, job.pct, job.preview);
      return;
    }
    job.msg = msg; job.pct = Math.max(job.pct, progressPct(msg));
    renderPainting();
    if (onMsg) onMsg(msg, job.pct);
  };
}
// a picture that was painting when the page was closed: pick the job up again and finish it
RESUME.paint = {
  attach(meta, id, msg) {
    const job = { key: meta.key, label: meta.label || 'Picture', msg: msg || 'Painting', pct: Math.max(1, progressPct(msg)), state: 'painting' };
    painting.jobs.push(job); renderPainting();
    if (meta.what === 'turnpic') picRunning.add(meta.turnId);
    const onMsg = meta.what === 'turnpic' ? turnPicProgress(meta) : null;
    const p = new Promise((res, rej) => { jobs[id] = { resolve: res, reject: rej, onProgress: paintProgress(job, meta.key, onMsg) }; });
    const prev = paintChain; paintChain = prev.then(() => p.catch(() => {}));
    const done = () => { livePreview.delete(meta.key); painting.jobs = painting.jobs.filter(j => j !== job); renderPainting(); refreshPaintTargets(meta.key); };
    p.then(r => safe(() => applyPaint(meta, r)), e => safe(() => failPaint(meta, e))).then(done);
    if (msg) paintProgress(job, meta.key, onMsg)(msg);
  },
  done(meta, r) { applyPaint(meta, r); },
  fail(meta, e) { failPaint(meta, e); },
};
function turnPicProgress(meta) {
  return (msg, pct, prev) => {
    const lt = turnVisible(meta.gameId) ? state.game.turns.find(x => x.id === meta.turnId) : null;
    const lv = lt && lt.versions[meta.vIndex];
    if (lv) { lv.pic = { status: 'painting', msg, pct, file: meta.oldFile }; if (prev) livePreview.set('turn:' + meta.turnId, prev); renderPic(lt); }
  };
}
function applyPaint(meta, r) {
  if (meta.what === 'turnpic') {
    picRunning.delete(meta.turnId);
    if (r.note) toast(r.note);
    const g = gameById(meta.gameId), w = findWorld(meta.worldId);
    if (w) {
      if (!w.model && r.model && !w.imageModel) updateWorld(w.id, { model: r.model });   // one model per world keeps the look
      // 2.16: the first picture's LoRA set is kept for the whole story: no new merge on later turns
      if (r.lora_set && (!w.lockLoras || w.lockLoras.model !== r.model)) updateWorld(w.id, { lockLoras: { model: r.model, loras: r.lora_set } });
    }
    if (!g) return;
    if (r.face_refs) { g.faceRefs = g.faceRefs || {}; Object.entries(r.face_refs).forEach(([n, f]) => { if (!g.faceRefs[n]) g.faceRefs[n] = f; }); }
    const t = g.turns.find(x => x.id === meta.turnId), ver = t && t.versions[meta.vIndex];
    if (ver) ver.pic = { status: 'done', file: r.file, model: r.model_name || r.model, seed: r.seed, seconds: r.seconds, prompt: r.prompt,
      negative: r.negative, steps: r.steps, cfg: r.cfg, scheduler: r.scheduler, loras: r.loras, loraWhy: r.lora_why || [], people: r.people || [], timing: r.timing || '', shows: r.shows || [], depth: r.depth || '' };
    saveGame(g);
    if (t && turnVisible(g.id)) renderPic(t);
    if (meta.redo || meta.oldFile) gcPics();
  } else if (meta.what === 'cover') {
    updateWorld(meta.worldId, { cover: r.file });
    gcPics();
    toast('Cover ready: ' + (meta.title || ''));
    if ($('screen-home').classList.contains('active')) goHome();
  } else if (meta.what === 'portrait') {
    const g = gameById(meta.gameId); if (!g) return;
    g.portraits = g.portraits || {};
    g.portraits[meta.name] = r.file;
    saveGame(g); gcPics();
    if ($('sheet').classList.contains('open')) renderSheet();
  }
}
function failPaint(meta, e) {
  if (meta.what === 'turnpic') {
    picRunning.delete(meta.turnId);
    const g = gameById(meta.gameId); if (!g) return;
    const t = g.turns.find(x => x.id === meta.turnId), ver = t && t.versions[meta.vIndex];
    if (ver) { ver.pic = { status: 'error', msg: e.message, file: meta.oldFile }; saveGame(g); if (turnVisible(g.id)) renderPic(t); }
  } else if (meta.what === 'cover') toast('Cover failed: ' + e.message);
  else if (meta.what === 'portrait') toast('Portrait failed: ' + e.message);
}

function renderPainting() {
  const box = $('painting');
  const active = painting.jobs.find(j => j.state === 'painting') || painting.jobs[0];
  document.body.classList.toggle('has-painting', !!active);   // makes room below the bar, so it covers nothing
  if (!active) { box.classList.add('hidden'); return; }
  const waiting = painting.jobs.length - 1;
  $('painting-text').textContent = `${active.icon || '🎨'} ${active.label} · ${active.state === 'waiting' ? 'waiting' : friendlyMsg(active.msg)}${waiting > 0 ? ` (+${waiting} waiting)` : ''}`;
  $('painting-pct').textContent = active.pct + '%';
  const th = $('painting-thumb');
  if (th) { if (active.preview) { th.src = active.preview; th.classList.remove('hidden'); } else th.classList.add('hidden'); }
  $('painting-fill').style.width = active.pct + '%';
  box.classList.remove('hidden');
  // live overlays on covers and portraits
  painting.jobs.forEach(j => {
    document.querySelectorAll(`[data-paint-key="${CSS.escape(j.key)}"] .pct-text`).forEach(e => { e.textContent = (j.state === 'waiting' ? 'Waiting' : j.pct + '%'); });
    document.querySelectorAll(`[data-paint-key="${CSS.escape(j.key)}"] .fill`).forEach(e => { e.style.width = j.pct + '%'; });
    if (j.preview) document.querySelectorAll(`[data-paint-key="${CSS.escape(j.key)}"]`).forEach(e => {
      let im = e.querySelector('img.live-prev');
      if (!im) { im = document.createElement('img'); im.className = 'live-prev'; e.prepend(im); e.classList.add('has-live'); }
      im.src = j.preview;
    });
  });
}
function refreshPaintTargets(key) {
  if ($('screen-home').classList.contains('active') && state.tab === 'worlds') renderWorlds();
  if ($('sheet').classList.contains('open')) renderSheet();
}
const coverWaitHtml = key => { const j = jobFor(key); return j ? `<div class="cover-wait${j.preview ? ' has-live' : ''}" data-paint-key="${esc(key)}">${j.preview ? `<img class="live-prev" src="${j.preview}">` : ''}<div class="spinner"></div><span class="pct-text">${j.state === 'waiting' ? 'Waiting' : j.pct + '%'}</span><div class="bar"><div class="fill" style="width:${j.pct}%"></div></div></div>` : ''; };

function findTurn(turnId) {
  if (state.game) { const t = state.game.turns.find(x => x.id === turnId); if (t) return { g: state.game, t }; }
  for (const g of allGames()) { const t = g.turns.find(x => x.id === turnId); if (t) return { g, t }; }
  return null;
}

// 1.92: turns whose picture is being painted now. Opening a story again (for example after Settings) started a second
// job for the same picture, which repainted it from the start after the first one finished.
const picRunning = new Set();
function queueTurnPic(turnId, redo = false, init = null) {
  if (picRunning.has(turnId) && !redo && !init) return;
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
  // image to image: an explicit start picture (redo with a strength, or the user's own picture), else the
  // previous picture when the story is still in the same place, so the place keeps its look
  const ps = picSettings();
  if (init && init.file) { payload.init_file = init.file; payload.init_strength = init.strength; if (init.edit) payload.edit = init.edit; if (init.detail) payload.detail = true; }
  else if (!redo && ps.same_place !== false) {
    const i = g.turns.indexOf(t), prev = g.turns.slice(0, i).reverse().map(cur).find(x => x && x.pic && x.pic.status === 'done' && x.pic.file);
    const place = s => String((s && s.place) || '').trim().toLowerCase();
    if (prev && place(ver.state) && place(prev.state) === place(ver.state)) {
      payload.init_file = prev.pic.file; payload.init_strength = ps.same_place_strength || 0.7;
      // 1.62: with the home server, the story edits the last picture (only what changed is repainted) instead of repainting it all
      if (ps.scene_edit !== false && prev.tags) { payload.scene_edit = true; payload.prev_tags = prev.tags; }
    }
  }
  const cp = castPicFor(Object.assign({}, w, { castPics: Object.assign({}, w.castPics || {}, g.castPics || {}) }), ver.focus);
  if (cp && !(init && (init.edit || init.detail))) { payload.cast_pic = cp.file; payload.cast_creature = !!cp.creature; }
  // 1.112: same faces: each character's reference face (its portrait first, else the first clear face Stories kept)
  payload.faces = faceRefsFor(g);
  useApproved(payload, g);
  state.world = prevWorld;
  picRunning.add(turnId);
  const meta = { what: 'turnpic', gameId: g.id, worldId: g.worldId, turnId, vIndex, oldFile, redo };
  paintJob(payload, turnPicProgress(meta), `Turn ${g.turns.indexOf(t) + 1} picture`, null, meta).catch(() => {});
}

async function paintCover(worldId) {
  const w = findWorld(worldId);
  if (!engineStatus().llm) { toast('Get the story AI first'); return; }
  const key = 'cover:' + worldId;
  if (jobFor(key)) { toast('The cover is already being painted'); return; }
  painting.jobs.push({ key, label: 'Cover: ' + w.title, msg: 'The story AI is planning the picture (slow after a pause)', pct: 0, state: 'painting' });
  renderPainting(); refreshPaintTargets();
  const planJob = painting.jobs[painting.jobs.length - 1];
  try {
    const tags = w.coverTags || (await nativeCall('tags', { text: `${w.title}. ${w.premise}` })).tags;
    const prev = state.world; state.world = w;
    const payload = { world: worldForNative(initialState(w)), tags, focus: w.coverTags ? '' : 'scene', turn: 0, redo: true, file: `cover_${w.id}_${uid()}` };
    state.world = prev;
    painting.jobs = painting.jobs.filter(j => j !== planJob);
    await paintJob(payload, null, 'Cover: ' + w.title, key, { what: 'cover', worldId, title: w.title }).catch(() => {});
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
  const cpp = castPicFor(state.world, isHero ? 'hero' : name);
  if (cpp) { payload.cast_pic = cpp.file; payload.cast_creature = !!cpp.creature; }
  try {
    const pr = paintJob(payload, null, 'Portrait: ' + (isHero ? state.world.hero : name), key, { what: 'portrait', gameId: g.id, name });
    renderSheet();
    await pr.catch(() => {});
  } catch (e) { toast('Portrait failed: ' + e.message); }
}

// delete picture files nothing points to any more
// 1.112: name (as the picture engine names people: "hero" for the player) -> reference face file
// 2.33: character sheets: an approved portrait fixes the face, the hair and the clothes. g.approved = { '__hero' or name: looks }
function approvedLook(g, key) {
  const a = (g && g.approved) || {};
  const k = Object.keys(a).find(x => x.toLowerCase() === String(key).toLowerCase());
  return k ? a[k] : '';
}
function useApproved(payload, g) {
  const a = Object.entries(g.approved || {}).filter(([, v]) => v); if (!a.length) return;
  payload.world.cast = Object.assign({}, payload.world.cast);
  payload.approved = a.map(([k, v]) => {
    if (k === '__hero') { payload.world.hero_look = v; return 'hero'; }
    payload.world.cast[k] = v; return k;
  });
}
async function approveSheet(key) {
  const g = state.game, st = curState(), hero = key === '__hero', who = hero ? state.world.hero : key;
  const now = hero ? st.heroLook : st.cast[key];
  let words = '';
  toast('Reading the portrait (up to 2 minutes)');
  try { words = (await nativeCall('describe', { file: g.portraits[key] })).looks || ''; } catch (e) { }
  const v = await askText(`Looks of ${who} in every picture: hair, face, clothes with colours.` + (words ? ' Read from the portrait; change what is wrong.' : ' The home server could not read the portrait, so these are the words it was painted from.'), words || now || '');
  if (v == null || !v.trim()) return;
  g.approved = Object.assign({}, g.approved || {}, { [key]: v.trim() });
  editState(s => { if (hero) s.heroLook = v.trim(); else s.cast[key] = v.trim(); });
  toast(`${who} is approved: this face, hair and clothes are used in every picture`);
}

function faceRefsFor(g) {
  const out = Object.assign({}, g.faceRefs || {});
  Object.entries(g.portraits || {}).forEach(([k, f]) => { if (f) out[k === '__hero' ? 'hero' : k] = f; });
  return out;
}

function gcPics() {
  if (!NATIVE) return;
  if (Object.keys(pend.all()).length) return;   // 2.29: a picture may be finished but not yet saved in its story
  const used = new Set();
  allWorlds().forEach(w => { w.cover && used.add(w.cover); Object.values(w.castPics || {}).forEach(c => c && c.file && used.add(c.file)); });
  allGames().forEach(g => {
    Object.values(g.portraits || {}).forEach(f => used.add(f));
    Object.values(g.faceRefs || {}).forEach(f => used.add(f));
    Object.values(g.castPics || {}).forEach(c => c && c.file && used.add(c.file));
    g.turns.forEach(t => (t.versions || []).forEach(v => { if (v.pic && v.pic.file) used.add(v.pic.file); if (v.pic && v.pic.depth) used.add(v.pic.depth); }));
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
  const liveNow = t.live || liveText.get(t.id);
  if (t.status === 'writing' && liveNow) {
    html += `<div class="msg"><div class="story-card live"><div class="text">${paras(liveNow)}<span class="caret"></span></div></div></div>`;
  } else if (t.status === 'writing') {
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
      ${v.end ? `<div class="secret" style="background:${v.end === 'WIN' ? '#123524;color:#4ade80' : '#3b1418;color:#f87171'}"><b>${v.end === 'WIN' ? '🏆 Victory!' : '💀 Defeat'}</b> ${esc((v.end === 'WIN' ? state.world.victoryText : state.world.defeatText) || (v.end === 'WIN' ? 'You won this story. You can keep playing if you like.' : 'Your adventure ends here. Go back a turn, or keep playing.'))}</div>` : ''}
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
  if (p.status === 'done' || p.status === 'error') livePreview.delete('turn:' + t.id);
  if (p.status === 'done') {
    slot.innerHTML = `<div class="pic ${shape}">${img}</div><div class="pic-cap">${esc(picCaption(v, p))}</div>`;
    slot.querySelector('img').onclick = () => openViewer(t);
    { const im = slot.querySelector('img'), fit = () => { if (im.naturalWidth) im.parentElement.style.aspectRatio = im.naturalWidth + ' / ' + im.naturalHeight; };
      if (im.complete) fit(); else im.addEventListener('load', fit, { once: true }); }
    Living.attach(slot.querySelector('.pic'), p, (v.tags || '') + ' ' + (v.narrative || '').slice(0, 600));
  } else if (p.status === 'error') {
    slot.innerHTML = `<div class="pic ${shape}">${img}<div class="pic-wait"><span class="err">Picture failed: ${esc(p.msg)}</span><button class="soft-btn">Try again</button></div></div>`;
    slot.querySelector('button').onclick = () => queueTurnPic(t.id, true);
  } else {
    const pct = p.pct || 0;
    // 2.1: the live picture while it paints, with the progress over its lower part
    const lp = livePreview.get('turn:' + t.id);
    if (lp && p.status !== 'queued') {
      slot.innerHTML = `<div class="pic ${shape}"><img class="live-prev" src="${lp}" alt=""><div class="pic-wait live"><span>${esc(`${friendlyMsg(p.msg)} · ${pct}%`)}</span><div class="bar"><div class="fill" style="width:${pct}%"></div></div></div></div>`;
      return;
    }
    slot.innerHTML = `<div class="pic ${shape}">${img}<div class="pic-wait" style="${p.file ? 'background:rgba(11,16,38,.6)' : ''}"><div class="spinner"></div><span>${esc(p.status === 'queued' ? 'Picture waiting its turn' : `${friendlyMsg(p.msg)} · ${pct}%`)}</span>${p.status === 'queued' ? '' : `<div class="bar"><div class="fill" style="width:${pct}%"></div></div>`}</div></div>`;
  }
}

// 1.92: what the picture shows, as Infinite Worlds does: the people in it, else the place
function picCaption(v, p) {
  let names = (p && p.shows) || [];
  if (!names.length && v && v.focus && !/^scene$/i.test(v.focus)) names = [/^hero$/i.test(v.focus) ? (state.world && state.world.hero) || 'You' : v.focus];
  const place = String((v && v.place) || (v && v.state && v.state.place) || '').split(/\s[–-]\s|,/)[0].trim();
  if (names.length) return '👤 ' + (names.length > 1 ? names.slice(0, -1).join(', ') + ' and ' + names[names.length - 1] : names[0]);
  return place ? '🏞 ' + place : '🏞 The scene';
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

// 1.95: pinch, drag and double-tap zoom in the picture viewer (1x to 6x)
const Zoom = (() => {
  let s = 1, x = 0, y = 0, pts = new Map(), start = null, lastTap = 0;
  const box = () => $('viewer-zoom'), img = () => $('viewer-img');
  function clamp() {
    const b = box().getBoundingClientRect();
    s = Math.min(6, Math.max(1, s));
    x = Math.min(0, Math.max(b.width * (1 - s), x)); y = Math.min(0, Math.max(b.height * (1 - s), y));
  }
  function apply() { clamp(); img().style.transform = `translate(${x}px, ${y}px) scale(${s})`; }
  function reset() { s = 1; x = 0; y = 0; pts.clear(); start = null; apply(); }
  function zoomAt(cx, cy, ns) { const k = ns / s; x = cx - (cx - x) * k; y = cy - (cy - y) * k; s = ns; apply(); }
  function local(e) { const b = box().getBoundingClientRect(); return { x: e.clientX - b.left, y: e.clientY - b.top }; }
  function init() {
    const el = box();
    el.addEventListener('pointerdown', e => {
      el.setPointerCapture(e.pointerId); pts.set(e.pointerId, local(e));
      if (pts.size === 1) {
        const now = Date.now(), p = local(e);
        if (now - lastTap < 300) { zoomAt(p.x, p.y, s > 1.2 ? 1 : 2.5); lastTap = 0; } else lastTap = now;
      }
      begin();
    });
    el.addEventListener('pointermove', e => {
      if (!pts.has(e.pointerId) || !start) return;
      pts.set(e.pointerId, local(e));
      const a = [...pts.values()];
      if (a.length >= 2 && start.d) {
        const c = { x: (a[0].x + a[1].x) / 2, y: (a[0].y + a[1].y) / 2 }, d = Math.hypot(a[0].x - a[1].x, a[0].y - a[1].y);
        const ns = Math.min(6, Math.max(1, start.s * d / start.d)), k = ns / start.s;
        s = ns; x = c.x - (start.c.x - start.x) * k; y = c.y - (start.c.y - start.y) * k; apply();
      } else if (a.length === 1 && s > 1) { x = start.x + a[0].x - start.c.x; y = start.y + a[0].y - start.c.y; apply(); }
    });
    const up = e => { pts.delete(e.pointerId); begin(); };
    el.addEventListener('pointerup', up); el.addEventListener('pointercancel', up);
  }
  function begin() {
    const a = [...pts.values()];
    if (!a.length) { start = null; return; }
    const c = a.length >= 2 ? { x: (a[0].x + a[1].x) / 2, y: (a[0].y + a[1].y) / 2 } : a[0];
    start = { s, x, y, c, d: a.length >= 2 ? Math.hypot(a[0].x - a[1].x, a[0].y - a[1].y) : 0 };
  }
  return { init, reset };
})();

function openViewer(t) {
  const p = cur(t).pic;
  $('viewer-img').src = picUrl(p.file);
  Zoom.reset();
  $('viewer-info').textContent = `${p.model || ''} · ${p.steps || '?'} steps · CFG ${p.cfg || '?'} · ${p.scheduler || ''} · seed ${p.seed || ''} · ${p.seconds || '?'} s` +
    (p.loras && p.loras.length ? `\nLoRAs: ${p.loras.join(', ')}` : '') +
    (p.loraWhy && p.loraWhy.length ? '\n' + p.loraWhy.map(x => '  ' + x).join('\n') : '') +
    (p.timing ? `\n\nTime by stage: ${p.timing}` : '') + (p.prompt ? `\n\nPrompt: ${p.prompt}` : '') + (p.negative ? `\n\nNegative: ${p.negative}` : '');
  $('viewer-save').onclick = () => toast(NATIVE && NATIVE.saveToGallery(p.file) ? 'Saved to Gallery (Easel/Stories)' : 'Could not save');
  $('viewer-redo').onclick = () => { $('viewer').classList.add('hidden'); queueTurnPic(t.id, true); };
  $('viewer-i2i').innerHTML = [['Touch up', 0.3], ['Restyle', 0.5], ['Reimagine', 0.75]].map(([l, v]) => `<button class="soft-btn" data-st="${v}">${l}</button>`).join('') +
    '<button class="soft-btn" data-detail="1">✨ More detail</button><button class="soft-btn" data-mine="1">📷 Start from my picture</button>';
  $('viewer-i2i').querySelector('[data-detail]').onclick = () => { $('viewer').classList.add('hidden'); queueTurnPic(t.id, true, { file: p.file, strength: 0.3, detail: true }); toast('Adding detail: about 10 minutes'); };
  $('viewer-i2i').querySelectorAll('[data-st]').forEach(b => { b.onclick = () => { $('viewer').classList.add('hidden'); queueTurnPic(t.id, true, { file: p.file, strength: parseFloat(b.dataset.st) }); }; });
  $('viewer-i2i').querySelector('[data-mine]').onclick = async () => {
    try { const r = await nativeCall('pickCastPic', {}); $('viewer').classList.add('hidden'); queueTurnPic(t.id, true, { file: r.file, strength: 0.6 }); }
    catch (e) { if (!/No picture/.test(e.message)) toast('Could not use the picture: ' + e.message); }
  };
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
    const cpic = (w.castPics || {})[key];
    const img = cpic ? `<img src="${picUrl(cpic.file)}" alt="">` : g.portraits && g.portraits[key] ? `<img src="${picUrl(g.portraits[key])}" alt="">` : '👤';
    return img + (j ? `<span class="pct" data-paint-key="${esc(pk)}"><span class="pct-text">${j.state === 'waiting' ? '…' : j.pct + '%'}</span></span>` : '');
  };
  const castBtns = key => {
    const has = (w.castPics || {})[key];
    return `<button data-castpic="${esc(key)}">📷 ${has ? 'New picture' : 'My picture'}</button>` +
      (g.portraits && g.portraits[key] && !has ? `<button data-castport="${esc(key)}">⤴ Use portrait</button>` : '') +
      (has ? `<button data-castdel="${esc(key)}">✕ Picture</button>` : '') +
      ((g.faceRefs || {})[key === '__hero' ? 'hero' : key] ? `<button data-forgetface="${esc(key)}" title="Pictures keep this face; forget it to get a new one">↺ New face</button>` : '') +
      (g.portraits && g.portraits[key] ? (approvedLook(g, key) ? `<button data-unapprove="${esc(key)}" title="The story may change these looks again">🔒 Approved: unlock</button>` : `<button data-approve="${esc(key)}" title="Use this face, hair and clothes in every picture">✓ Approve</button>`) : '');
  };
  const skills = Object.entries(parseKV(w.skills));
  const track = Object.entries(st.track || {});
  const lastV = [...g.turns].reverse().map(cur).find(Boolean);
  const evs = parseEvents(w.events);
  let h = `<div class="sec"><h4>You</h4>
    <div class="person"><div class="avatar">${portrait('__hero')}</div><div class="who"><b>${esc(w.hero)}</b><span>${esc(st.heroLook || 'Looks not set yet')}</span>
    <div class="acts"><button data-portrait="__hero">🎨 Portrait</button>${castBtns('__hero')}${sto ? '<button data-edit-look="__hero">✎ Looks</button>' : ''}</div></div></div>
    ${w.objective ? `<p><b>Goal:</b> ${esc(w.objective)}</p>` : ''}
    ${w.background ? `<p class="muted">${esc(w.background)}</p>` : ''}</div>`;
  if (skills.length) h += `<div class="sec"><h4>Skills</h4>${skills.map(([k, v]) => `<div class="kv"><span>${esc(k)}</span><b>${esc(v)}</b></div>`).join('')}</div>`;
  h += `<div class="sec"><h4>Tracked${sto ? '<button id="add-track">+ Add</button>' : ''}</h4>${track.length ? track.map(([k, v]) => `<div class="kv"><span>${esc(k)}</span><b>${esc(v)}</b>${sto ? `<button data-edit-track="${esc(k)}" style="background:none;border:none;color:var(--accent-dark)">✎</button>` : ''}</div>`).join('') : '<p class="muted">Nothing tracked in this world.</p>'}</div>`;
  const cast = Object.entries(st.cast || {});
  h += `<div class="sec"><h4>Characters met</h4>${cast.length ? cast.map(([k, v]) => `<div class="person"><div class="avatar">${portrait(k)}</div><div class="who"><b>${esc(k)}</b><span>${esc(v)}</span>
    <div class="acts"><button data-portrait="${esc(k)}">🎨 Portrait</button>${castBtns(k)}${sto ? `<button data-edit-look="${esc(k)}">✎ Looks</button>` : ''}</div></div></div>`).join('') : '<p class="muted">No one yet.</p>'}</div>`;
  if (evs.length) h += `<div class="sec"><h4>Events</h4>${evs.map(e => `<p>${st.fired.includes(e.n) ? '✓' : '○'} ${sto || st.fired.includes(e.n) ? esc(e.text) : '<span class="muted">A hidden event</span>'}</p>`).join('')}</div>`;
  if (g.summary) h += `<div class="sec"><h4>Story so far</h4><p>${esc(g.summary)}</p></div>`;
  // 1.112: the story memory: key facts the storyteller keeps true; filled by the summary step, editable here
  h += `<div class="sec"><h4>Story memory</h4><p class="muted">Facts the storyteller must keep true (one per line). Stories updates this every few turns; you can change it any time.</p>
    <textarea id="memory-edit" rows="6" placeholder="- Mara owes you a favour&#10;- You carry the silver key">${esc(g.memory || '')}</textarea>
    <div class="acts"><button id="memory-save">Save memory</button></div></div>`;
  if (sto && lastV && lastV.secret) h += `<div class="sec"><h4>Secret info</h4><p>${esc(lastV.secret)}</p></div>`;
  $('sheet-body').innerHTML = h;
  $('sheet-body').querySelectorAll('[data-portrait]').forEach(b => { b.onclick = () => paintPortrait(b.dataset.portrait); });
  $('sheet-body').querySelectorAll('[data-approve]').forEach(b => { b.onclick = () => approveSheet(b.dataset.approve); });
  $('sheet-body').querySelectorAll('[data-unapprove]').forEach(b => { b.onclick = () => { const a = Object.assign({}, g.approved || {}); delete a[b.dataset.unapprove]; g.approved = a; saveGame(g); renderSheet(); toast('Unlocked: the story may change these looks'); }; });
  if ($('memory-save')) $('memory-save').onclick = () => { g.memory = $('memory-edit').value.trim(); saveGame(g); toast('Story memory saved'); };
  $('sheet-body').querySelectorAll('[data-forgetface]').forEach(b => { b.onclick = () => {
    const k = b.dataset.forgetface === '__hero' ? 'hero' : b.dataset.forgetface;
    if (g.faceRefs) delete g.faceRefs[k];
    saveGame(g); gcPics(); renderSheet(); toast('The next picture gives a new face');
  }; });
  $('sheet-body').querySelectorAll('[data-castpic]').forEach(b => {
    b.onclick = async () => {
      const k = b.dataset.castpic;
      const creature = k !== '__hero' && /dragon|beast|creature|monster|wolf|horse|cat|dog|bird|animal|golem|spider/i.test(st.cast[k] || '');
      await pickCastPicFor(w, k, creature, renderSheet);
    };
  });
  $('sheet-body').querySelectorAll('[data-castport]').forEach(b => {
    b.onclick = () => { const k = b.dataset.castport; w.castPics = Object.assign({}, w.castPics || {}, { [k]: { file: g.portraits[k], creature: false } }); saveWorlds(); renderSheet(); toast('Scenes with this character now use this portrait'); };
  });
  $('sheet-body').querySelectorAll('[data-castdel]').forEach(b => {
    b.onclick = () => { const k = b.dataset.castdel; const c = Object.assign({}, w.castPics || {}); delete c[k]; w.castPics = c; saveWorlds(); renderSheet(); gcPics(); };
  });
  $('sheet-body').querySelectorAll('[data-edit-look]').forEach(b => {
    b.onclick = async () => {
      const k = b.dataset.editLook, hero = k === '__hero';
      const v = await askText(`Looks of ${hero ? w.hero : k} (pictures use this)`, hero ? st.heroLook : st.cast[k]);
      if (v != null && approvedLook(g, k)) g.approved = Object.assign({}, g.approved, { [k]: v.trim() });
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
  $('s-living').checked = state.prefs.living !== false;
  $('s-living-k').value = String(state.prefs.livingStrength || 1);
  $('s-cast-insert').checked = p.cast_insert !== false;
  $('s-cast-evolve').checked = p.cast_evolve !== false;
  $('s-scene-edit').checked = p.scene_edit !== false;
  $('s-fast-decode').checked = p.fast_decode !== false;
  $('s-fast-encode').checked = p.fast_encode !== false;
  $('s-sdxl-face').checked = !!p.sdxl_face;
  $('s-face-all').checked = !!p.face_all;
  $('s-per-person').checked = p.per_person !== false;
  $('s-depth-motion').checked = p.depth_motion !== false;
  $('s-keep-layout').checked = p.keep_layout !== false;
  $('s-face-lock').checked = p.face_lock !== false;
  $('s-group-pose').checked = p.group_pose !== false; $('s-people-check').checked = p.people_check !== false; $('s-check-edits').checked = p.check_edits !== false;
  $('s-max-people').value = p.max_people || 4; $('s-face-max').value = p.face_max || 3; $('s-detail-every').checked = !!p.detail_every; $('s-detail-k').value = p.detail_strength || 0.3;
  $('s-live-preview').checked = p.live_preview !== false;
  $('s-hero-pics').value = p.hero_pics || 'auto';
  $('s-same-place').checked = p.same_place !== false;
  $('s-same-place-k').value = p.same_place_strength ?? 0.7;
  $('s-cast-blend').value = p.cast_blend ?? 0.3;
  $('s-cast-mode').value = p.cast_blend_mode || 'edges';
  renderHome(); renderKeys();
  $('s-safety-mode').value = p.safety_mode || 'explicit';
  $('s-safety-neg').value = p.safety_negative ?? (st.safety_negative || '');
  $('s-safety-trig').value = p.safety_triggers || '';
  $('s-safety-swap').checked = p.safety_swap !== false;
  $('s-keep-clothed').checked = p.keep_clothed === true;
  $('s-safety').textContent = 'Fixed, cannot be changed: a picture that is sexual and names a child or teen is not painted, a non-sexual picture that names a child or teen always gets "fully clothed", and the story AI never writes sexual content with anyone under 18.';
  $('s-fast-steps').value = p.fast_steps; $('s-fast-cfg').value = p.fast_cfg;
  $('s-use-card').checked = p.use_card; $('s-steps').value = p.steps; $('s-cfg').value = p.cfg;
  $('s-scheduler').innerHTML = SCHEDULERS.map(x => `<option${x === p.scheduler ? ' selected' : ''}>${x}</option>`).join('');
  $('s-manual').classList.toggle('hidden', p.use_card);
  $('s-face').checked = p.face; $('s-loras-auto').checked = p.loras_auto; $('s-lock-loras').checked = p.lock_loras !== false;
  $('s-speed-lora').checked = p.speed_lora !== false; $('s-style-steps').value = p.style_guide_steps ?? 2; $('s-style-guide').value = p.style_guide ?? 2;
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
  $('s-fact-check').checked = sto.fact_check !== false;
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
function renderKeys() {
  let has = false; try { has = NATIVE ? JSON.parse(NATIVE.keysGet()).civitai : false; } catch (e) {}
  $('s-civitai-key').value = '';
  $('s-civitai-result').textContent = has ? 'A Civitai key is saved. Paste a new one to replace it, or save an empty box to remove it.' : 'No key saved.';
  $('s-civitai-save').onclick = async () => {
    try { const r = await nativeCall('keysSave', { civitai: $('s-civitai-key').value.trim() }); $('s-civitai-key').value = ''; $('s-civitai-result').textContent = r.civitai ? 'Key saved.' : 'No key saved.'; }
    catch (e) { $('s-civitai-result').textContent = 'Could not save: ' + e.message; }
  };
}
function renderHome() {
  const h = (engineStatus().home) || {};
  $('s-home-on').checked = !!h.on;
  const us = String(h.url || '').split(/[\s,;]+/).filter(Boolean);
  $('s-home-url').value = us[0] || '';
  $('s-home-url2').value = us.slice(1).join(' ');
  $('s-home-paste').value = '';
  $('s-home-paste').oninput = () => {
    const t = $('s-home-paste').value;
    const found = t.match(/https?:\/\/[^\s<>]+/g) || [];
    const lan = found.find(u => /\/\/(192\.168|10\.|172\.)/.test(u)), away = found.find(u => u !== lan);
    const k = t.match(/Key:\s*(\S+)/i);
    if (lan) $('s-home-url').value = lan;
    if (away) $('s-home-url2').value = away;
    if (!lan && !away && found[0]) $('s-home-url').value = found[0];
    if (k) $('s-home-key').value = k[1];
    if (found.length || k) { $('s-home-on').checked = true; $('s-home-result').textContent = 'Filled in. Tap Save and test.'; }
  };
  $('s-home-model').value = h.model || '';
  $('s-home-key').value = '';
  $('s-home-key').placeholder = h.has_key ? 'A key is saved. Leave empty to keep it.' : 'Paste the key from the server setup';
  $('s-home-result').textContent = h.enabled ? 'Home server is on.' : '';
  $('s-home-save').onclick = async () => {
    const key = $('s-home-key').value.trim();
    const out = $('s-home-result'); out.textContent = 'Saving and testing… the first answer can take a minute.';
    try {
      await nativeCall('homeSave', { url: [$('s-home-url').value.trim(), $('s-home-url2').value.trim()].filter(Boolean).join('\n'), key, keep_key: !key, model: $('s-home-model').value.trim(), on: $('s-home-on').checked });
      engineStatus(true);
      if (!$('s-home-on').checked) { out.textContent = 'Saved. The home server is off; the story AI on the phone is used.'; return; }
      const perm = await nativeCall('homePermission', {});
      const r = await nativeCall('homeTest', {});
      if (!r.ok && (perm.granted === false || r.lan_allowed === false)) r.error = 'Android is blocking home Wi-Fi addresses for Easel. Tap Save and test again and choose Allow, or allow "Nearby devices" for Easel in the phone settings. ' + r.error;
      out.textContent = r.ok ? `Works${r.via ? ' through ' + r.via : ''}. Model: ${r.model || 'unknown'} · reply in ${(r.chat_ms / 1000).toFixed(1)} s: “${r.reply}”` : 'Not working: ' + r.error;
    } catch (e) { out.textContent = 'Could not save: ' + e.message; }
  };
}
function renderLlmList() {
  const st = engineStatus(true), cur = currentLlm();
  const rows = [
    ['big', 'Big (7B)', 'Unrestricted · best stories · 1–3 min a turn · 5.5 GB', st.big],
    ['smart', 'Smart (3B)', 'Unrestricted · good · about 1 min · 2.2 GB', st.smart],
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
    if (!await confirmBox('Remove the big story AI? This frees about 5.5 GB. You can download it again later.', 'Remove')) return;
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
    speed_lora: $('s-speed-lora').checked, style_guide_steps: Math.max(0, Math.min(6, Math.round(num('s-style-steps', 2)))), style_guide: num('s-style-guide', 2),
    sdxl_steps: Math.round(num('s-sdxl-steps', 6)), sdxl_cfg: num('s-sdxl-cfg', 1), sdxl_scheduler: $('s-sdxl-scheduler').value,
    face: $('s-face').checked, loras_auto: $('s-loras-auto').checked, lock_loras: $('s-lock-loras').checked, max_loras: parseInt($('s-max-loras').dataset.value, 10),
    skip_loras: $('s-skip').value.split('\n').map(x => x.trim()).filter(Boolean).join(', '),
    skip_lora_words: $('s-skip-words').value.trim() === (st.default_skip_lora_words || '') ? null : $('s-skip-words').value.trim(),
    auto_engine: $('s-auto-engine').value,
    hero_pics: $('s-hero-pics').value,
    per_person: $('s-per-person').checked,
    depth_motion: $('s-depth-motion').checked,
    keep_layout: $('s-keep-layout').checked,
    face_lock: $('s-face-lock').checked,
    group_pose: $('s-group-pose').checked, people_check: $('s-people-check').checked, check_edits: $('s-check-edits').checked,
    max_people: Math.max(1, Math.min(4, Math.round(num('s-max-people', 4)))), face_max: Math.max(1, Math.min(4, Math.round(num('s-face-max', 3)))),
    detail_every: $('s-detail-every').checked, detail_strength: Math.max(0.15, Math.min(0.55, num('s-detail-k', 0.3))),
    live_preview: $('s-live-preview').checked,
    face_all: $('s-face-all').checked, cast_evolve: $('s-cast-evolve').checked, scene_edit: $('s-scene-edit').checked, fast_decode: $('s-fast-decode').checked, fast_encode: $('s-fast-encode').checked,
    sdxl_face: $('s-sdxl-face').checked, same_place: $('s-same-place').checked, same_place_strength: Math.max(0.3, Math.min(0.95, parseFloat($('s-same-place-k').value) || 0.7)), cast_insert: $('s-cast-insert').checked, cast_blend: Math.max(0, Math.min(0.8, parseFloat($('s-cast-blend').value) || 0)), cast_blend_mode: $('s-cast-mode').value,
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
    fact_check: $('s-fact-check').checked,
  };
  state.prefs.living = $('s-living').checked;
  state.prefs.livingStrength = parseFloat($('s-living-k').value) || 1;
  if (!state.prefs.living) Living.stop();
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
    g.turns.length > 1 && !state.busy && { icon: '↶', label: 'Undo the last turn', run: async () => {
      if (await confirmBox('Remove the last turn (your action and what happened)?', 'Undo')) {
        const last = g.turns[g.turns.length - 1]; rewindTo(g.turns.length - 2);
        if (last && last.action) { $('action-input').value = last.action; autoGrow($('action-input')); }
      } } },
    { icon: '⧉', label: 'Save a copy of this story', run: () => { copyGame(g); toast('Copy saved in Stories'); } },
    { icon: '↺', label: 'Restart (new story in this world)', run: async () => { if (await confirmBox('Start this world again? This story stays in your Stories list.', 'Restart')) startGame(w.id); } },
    { icon: '📄', label: 'Download as PDF', run: printPdf },
    { icon: '📖', label: 'Comic view', run: openComic },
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
  actionSheet(cur === 'home' ? 'Story AI: your home server is in use (phone AI is the fallback)' : 'Story AI (writes the story)', [
    item('big', 'Big (7B)', 'best stories, 1–3 min a turn', s.big),
    item('smart', 'Smart (3B)', 'good, about 1 min', s.smart),
    item('fast', 'Fast (1.5B)', 'quick, weakest', s.fast),
    !s.big && { icon: '⤓', label: 'Get the big story AI (unrestricted, 5.5 GB)', run: getBigLlm },
    !s.smart && { icon: '⤓', label: 'Get the smart story AI (unrestricted, 2.2 GB)', run: async () => { toast('Downloading the smart story AI…'); try { await nativeCall('installLlm', { smart: true }); engineStatus(true); toast('Smart story AI installed'); } catch (e) { toast('Download failed: ' + e.message); } } },
  ]);
}

function pictureMenu() {
  const w = state.world;
  const lab = (arr, v) => (arr.find(x => x[0] === v) || arr[0])[1];
  actionSheet('Pictures for this world', [
    { icon: '🖼', label: 'When to paint', opt: lab(ILLUSTRATE, w.illustrate), run: () => pick('When to paint', ILLUSTRATE, w.illustrate, v => updateWorld(w.id, { illustrate: v })) },
    { icon: '🎨', label: 'Art style', opt: lab(STYLES, w.style), run: () => pick('Art style (new pictures)', STYLES, w.style, v => updateWorld(w.id, { style: v, model: '', lockLoras: null })) },
    { icon: '▭', label: 'Shape', opt: lab(SHAPES, w.shape), run: () => pick('Picture shape', SHAPES, w.shape, v => updateWorld(w.id, { shape: v })) },
    { icon: '🧠', label: 'Picture model', opt: w.imageModel || (w.model ? w.model + ' (auto)' : 'Auto'), run: () => {
      const names = engineStatus(true).model_names || [];
      const xl = engineStatus().sdxl_models || [];
      pick('Picture model', [['', 'Auto (see Settings: Auto picture engine)'], ...names.map(n => [n, xl.includes(n) ? n + ' · SDXL (slower, 1024 px, no LoRAs)' : n])], w.imageModel, v => updateWorld(w.id, { imageModel: v, model: '', lockLoras: null }));
    } },
    { icon: '🖌', label: 'Easel style', opt: w.easelStyle || 'none', run: () => {
      const names = engineStatus(true).easel_styles || [];
      if (!names.length) { toast('No saved styles yet. In Easel, open Style and tap "Save these settings as a style".'); return; }
      pick('Easel style (its words, LoRAs, model and settings)', [['', 'None'], ...names.map(n => [n, n])], w.easelStyle || '', v => updateWorld(w.id, { easelStyle: v, lockLoras: null, model: '' }));
    } },
    { icon: '🔒', label: 'Story LoRAs', opt: w.lockLoras ? ((w.lockLoras.loras || []).map(l => l.name).join(', ') || 'none') + ' (kept)' : 'next picture picks', run: () => { updateWorld(w.id, { lockLoras: null }); toast('The next picture picks new LoRAs, then they are kept.'); pictureMenu(); } },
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
  $('fab').onclick = () => state.tab === 'stories' ? goHome('worlds') : newWorldMenu();
  $('maker-back').onclick = () => goHome('worlds');
  $('maker-clear').onclick = async () => { if (await confirmBox('Clear everything on this screen and start again?', 'Clear')) { makerClear(); renderMaker(); } };
  $('import-btn').onclick = importMenu;
  $('world-sheet').onclick = e => { if (e.target.id === 'world-sheet') $('world-sheet').classList.add('hidden'); };
  $('action-sheet').onclick = e => { if (e.target.id === 'action-sheet') $('action-sheet').classList.add('hidden'); };
  $('as-cancel').onclick = () => $('action-sheet').classList.add('hidden');

  $('editor-back').onclick = () => window.easelBack();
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
  $('comic-btn').onclick = openComic;
  $('comic-close').onclick = () => { $('comic').classList.add('hidden'); Living.stop(); Living.pick(); };
  $('comic-pdf').onclick = () => printComic();
  $('chat-titles').onclick = openSheet;
  $('sheet-close').onclick = closeSheet;
  $('sheet-backdrop').onclick = closeSheet;
  $('director-btn').onclick = toggleStoryteller;
  $('send-btn').onclick = send;
  const ai = $('action-input');
  ai.addEventListener('input', () => autoGrow(ai));
  ai.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); } });
  $('viewer-close').onclick = () => $('viewer').classList.add('hidden');
  Zoom.init();

  resync();
  goHome(allGames().length ? 'stories' : 'worlds');
});


// ------------------------------------------------------------------ living pictures
// Each finished scene picture gently moves: people breathe and sway (boxes from the engine's person finder),
// the camera drifts, and weather or mood particles come from the scene's words. Drawn live with WebGL,
// only for the picture most in view, so it costs no painting time and little battery.
const Living = (() => {
  const items = new Map();   // container -> item
  let active = null, raf = 0;
  const io = 'IntersectionObserver' in window ? new IntersectionObserver(es => {
    es.forEach(e => { const it = items.get(e.target); if (it) it.ratio = e.isIntersecting ? e.intersectionRatio : 0; });
    pick();
  }, { threshold: [0, 0.25, 0.5, 0.75, 1] }) : null;
  const VS = 'attribute vec2 a;varying vec2 v;void main(){v=(a+1.0)*0.5;v.y=1.0-v.y;gl_Position=vec4(a,0.0,1.0);}';
  const FS = `#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying vec2 v;uniform sampler2D tx;uniform float t;uniform float k;uniform vec4 b[3];uniform int n;
    uniform float uf;uniform float uw;uniform float us;
    float hs(vec2 q){ return fract(sin(dot(q,vec2(127.1,311.7)))*43758.5453); }
    float vn(vec2 q){ vec2 i=floor(q), f=fract(q); f=f*f*(3.0-2.0*f);
      return mix(mix(hs(i),hs(i+vec2(1.0,0.0)),f.x),mix(hs(i+vec2(0.0,1.0)),hs(i+vec2(1.0,1.0)),f.x),f.y); }
    vec2 flow(vec2 q){ return vec2(vn(q)-0.5, vn(q+vec2(17.3,9.1))-0.5); }
    uniform vec2 sc;uniform vec2 of;uniform float fl;uniform sampler2D dt;uniform float hd;
    void main(){
      // 1.96: with a depth map the view sways slowly and near parts move more than far ones (2.5D); without one,
      // the old slow zoom and drift
      vec2 p;
      if(hd>0.5){ p=(v-0.5)/(1.0+0.035*k)+0.5; }
      else { p=(v-0.5)/(1.0+0.018*k*(0.5-0.5*cos(t*0.21)))+0.5+vec2(0.006*k*sin(t*0.13),0.004*k*sin(t*0.17)); }
      p=p*sc+of;
      if(hd>0.5){
        vec2 cam=vec2(sin(t*0.23)+0.35*sin(t*0.61+1.3), 0.55*sin(t*0.17+1.0))*0.011*k;
        float zf=0.012*k*(0.5-0.5*cos(t*0.19));
        vec2 q=p;
        for(int i=0;i<4;i++){ float dd=texture2D(dt,clamp(q,0.0,1.0)).r; q=p-cam*(dd-0.35)-(p-0.5)*zf*dd; }
        p=q;
      }
      vec2 d=vec2(0.0);
      // 1.97: parts of the scene move on their own: leaves and grass sway, water ripples and drifts, clouds drift.
      // Found by colour and place (no extra model): green for plants, blue-grey low in the picture for water,
      // bright upper sky for clouds. Only when the scene words mention them.
      vec4 c0=texture2D(tx,clamp(p,0.0,1.0));
      float dep=hd>0.5?texture2D(dt,clamp(p,0.0,1.0)).r:0.5;
      if(uf>0.5){ float g=smoothstep(0.02,0.10,c0.g-max(c0.r,c0.b)*0.92)*smoothstep(0.08,0.25,c0.g);
        vec2 w=flow(p*9.0+vec2(t*0.35,t*0.21)); d+=vec2(w.x,w.y*0.4)*0.010*k*g*(0.6+0.8*(1.0-p.y)); }
      if(uw>0.5){ float bl=smoothstep(0.0,0.08,c0.b-c0.r)*smoothstep(0.35,0.55,p.y)*(1.0-0.7*dep);
        d+=vec2(0.0035*k*sin(p.y*140.0+t*2.2)+0.004*k*(vn(vec2(p.x*12.0-t*0.6,p.y*40.0))-0.5), 0.0018*k*sin(p.x*90.0+t*1.7))*bl; }
      if(us>0.5){ float sk=smoothstep(0.55,0.8,dot(c0.rgb,vec3(0.33)))*(1.0-smoothstep(0.25,0.55,p.y))*(1.0-dep);
        d+=vec2(0.006*k*(vn(vec2(p.x*3.0+t*0.05,p.y*4.0))-0.5)+0.004*k*sin(t*0.07+p.y*6.0),0.0)*sk; }
      for(int i=0;i<3;i++){ if(i>=n) break; vec4 q=b[i]; float w=q.z-q.x, h=q.w-q.y, cx=(q.x+q.z)*0.5;
        float ph=float(i)*1.7, br=sin(t*1.25+ph), sw=sin(t*0.9+ph+0.8);
        float fx=exp(-pow((p.x-cx)/(0.55*w),2.0)); float inb=step(q.y-0.03,p.y)*step(p.y,q.w+0.02);
        float ty=q.y+0.40*h; float tb=exp(-pow((p.y-ty)/(0.14*h),2.0));
        d.y+=-0.010*k*h*br*tb*((p.y-ty)/(0.14*h))*fx*inb;
        float lo=clamp((p.y-(q.y+0.48*h))/(0.52*h),0.0,1.0); d.x+=0.010*k*w*sw*lo*lo*exp(-pow((p.x-cx)/(0.7*w),2.0))*inb;
        float hy=q.y+0.10*h; float hw=exp(-pow((p.y-hy)/(0.09*h),2.0))*exp(-pow((p.x-cx)/(0.22*w),2.0));
        d+=vec2(0.004*k*w*sin(t*0.6+ph+1.6),-0.003*k*h*br)*hw;
        // 1.97: hair around and below the head sways in a soft, uneven breeze (strongest at the sides and ends)
        float hr=exp(-pow((p.y-(q.y+0.17*h))/(0.13*h),2.0))*smoothstep(0.08*w,0.20*w,abs(p.x-cx))*exp(-pow((p.x-cx)/(0.34*w),2.0));
        vec2 hn=flow(vec2(p.x*20.0/w+t*0.5+ph, p.y*12.0/h-t*0.3));
        d+=vec2(0.012*k*w*hn.x,0.006*k*h*hn.y)*hr*inb;
        // cloth: hems and capes ripple a little, more towards the bottom
        float cl=smoothstep(q.y+0.45*h,q.y+0.95*h,p.y)*exp(-pow((p.x-cx)/(0.65*w),2.0));
        vec2 cn=flow(vec2(p.x*14.0/w-t*0.45+ph, p.y*10.0/h+t*0.2));
        d+=vec2(0.009*k*w*cn.x,0.003*k*h*cn.y)*cl*inb; }
      vec4 c=texture2D(tx,clamp(p-d,0.0,1.0)); c.rgb*=1.0+fl*(0.035*sin(t*7.3)+0.025*sin(t*13.1));
      gl_FragColor=c; }`;
  function effectsFor(words) {
    const w = words.toLowerCase(), has = re => re.test(w);
    return {
      snow: has(/\b(snow|snowy|blizzard|winter|frost|icy)\b/),
      rain: has(/\b(rain|raining|rainy|storm|stormy|downpour|drizzle)\b/),
      embers: has(/\b(fire|fires|flame|flames|torch|torches|campfire|bonfire|candle|candles|forge|lava|ember|embers|burning|hearth|fireplace)\b/),
      mist: has(/\b(mist|misty|fog|foggy|haze|smoke|smoky|steam|swamp|marsh)\b/),
      leaves: has(/\b(autumn|fall leaves|leaves|falling leaves|windy)\b/),
      fireflies: has(/\b(night|moonlight|dusk|twilight)\b/) && has(/\b(forest|woods|garden|meadow|swamp|field|grove)\b/),
      dust: has(/\b(dust|dusty|sunbeam|sunlight|library|attic|ruins|desert|cave|tomb|abandoned|old house)\b/),
      bubbles: has(/\b(underwater|ocean floor|beneath the waves|seabed|aquarium)\b/),
      foliage: has(/\b(forest|woods|tree|trees|jungle|grass|grassy|meadow|garden|field|fields|leaves|bushes|vines|grove|park|orchard|reeds)\b/),
      water: has(/\b(water|river|lake|sea|ocean|pond|stream|waves|shore|beach|harbor|harbour|dock|pier|bay|canal|waterfall|lagoon|swamp|marsh)\b/),
      sky: has(/\b(sky|clouds|cloudy|sunset|sunrise|horizon|outdoors|outside|cliff|mountain|mountains|hills|plains|valley)\b/),
    };
  }
  function attach(box, pic, words) {
    if (!box || !pic || !pic.file || !state.prefs.living) return;
    const img = box.querySelector('img'); if (!img) return;
    for (const [b] of items) if (!document.body.contains(b)) { items.delete(b); io && io.unobserve(b); }
    const it = { box, img, pic, fx: effectsFor(words), ratio: 0, parts: [], t0: performance.now() / 1000 };
    items.set(box, it);
    if (io) io.observe(box); else { it.ratio = 1; pick(); }
  }
  function pick() {
    let best = null;
    const comic = $('comic'), inComic = comic && !comic.classList.contains('hidden');
    for (const it of items.values()) if (document.body.contains(it.box) && it.ratio > 0.35 && (!inComic || comic.contains(it.box)) && (!best || it.ratio > best.ratio)) best = it;
    const vw = $('viewer'); if (vw && !vw.classList.contains('hidden') && vw._live) best = vw._live;
    if (best === active) return;
    stop(); if (best) start(best);
  }
  function stop() {
    cancelAnimationFrame(raf); raf = 0;
    if (active) { active.gl && active.gl.getExtension('WEBGL_lose_context') && active.gl.getExtension('WEBGL_lose_context').loseContext(); active.cv && active.cv.remove(); active.pc && active.pc.remove(); active.gl = null; }
    active = null;
  }
  function start(it) {
    const draw = () => {
      if (!it.img.complete || !it.img.naturalWidth) { it.img.onload = () => { if (active === it) start(it); }; return 'wait'; }
      const cv = document.createElement('canvas'); cv.className = 'live';
      const gl = cv.getContext('webgl', { premultipliedAlpha: false, antialias: false });
      if (!gl) return false;
      const sh = (ty, src) => { const o = gl.createShader(ty); gl.shaderSource(o, src); gl.compileShader(o); return o; };
      const pr = gl.createProgram(); gl.attachShader(pr, sh(gl.VERTEX_SHADER, VS)); gl.attachShader(pr, sh(gl.FRAGMENT_SHADER, FS)); gl.linkProgram(pr);
      if (!gl.getProgramParameter(pr, gl.LINK_STATUS)) return false;
      gl.useProgram(pr);
      const buf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, buf); gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
      const loc = gl.getAttribLocation(pr, 'a'); gl.enableVertexAttribArray(loc); gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
      const tex = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, tex);
      try { gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, it.img); } catch (e) { return false; }
      [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T].forEach(p => gl.texParameteri(gl.TEXTURE_2D, p, gl.CLAMP_TO_EDGE));
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      it.cv = cv; it.gl = gl; it.u = n => gl.getUniformLocation(pr, n);
      const ppl = (it.pic.people || []).slice(0, 3);
      const bl = it.u('b'); const arr = new Float32Array(12); ppl.forEach((q, i) => arr.set(q, i * 4)); gl.uniform4fv(bl, arr);
      gl.uniform1i(it.u('n'), ppl.length);
      gl.uniform1f(it.u('fl'), it.fx.embers ? 1 : 0);
      gl.uniform1f(it.u('uf'), it.fx.foliage ? 1 : 0); gl.uniform1f(it.u('uw'), it.fx.water ? 1 : 0); gl.uniform1f(it.u('us'), it.fx.sky ? 1 : 0);
      // 1.96: depth map (texture unit 1), loaded once it arrives
      gl.uniform1i(it.u('tx'), 0); gl.uniform1i(it.u('dt'), 1); gl.uniform1f(it.u('hd'), 0);
      if (it.pic.depth) {
        const di = new Image();
        di.onload = () => { if (it.gl !== gl) return; const dtx = gl.createTexture(); gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, dtx);
          try { gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, di); } catch (e) { gl.activeTexture(gl.TEXTURE0); return; }
          [gl.TEXTURE_WRAP_S, gl.TEXTURE_WRAP_T].forEach(p => gl.texParameteri(gl.TEXTURE_2D, p, gl.CLAMP_TO_EDGE));
          gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
          gl.activeTexture(gl.TEXTURE0); gl.uniform1f(it.u('hd'), 1); };
        di.src = picUrl(it.pic.depth);
      }
      it.box.appendChild(cv);
      const pc = document.createElement('canvas'); pc.className = 'live'; it.box.appendChild(pc); it.pc = pc;
      return true;
    };
    active = it;
    const ok = draw();
    if (ok === 'wait') return;
    if (!ok) { it.box.classList.add('drift'); return; }   // no WebGL: CSS drift only
    let last = 0;
    const frame = now => {
      raf = requestAnimationFrame(frame);
      if (now - last < 33) return; last = now;
      if (document.hidden) return;
      const gl = it.gl, cv = it.cv, r = it.box.getBoundingClientRect();
      const dpr = Math.min(window.devicePixelRatio || 1, 2), W = Math.max(2, Math.round(r.width * dpr)), H = Math.max(2, Math.round(r.height * dpr));
      if (cv.width !== W || cv.height !== H) { cv.width = W; cv.height = H; it.pc.width = W; it.pc.height = H; gl.viewport(0, 0, W, H); }
      // object-fit: cover mapping
      const ia = it.img.naturalWidth / it.img.naturalHeight, ca = W / H;
      let sx = 1, sy = 1; if (ia > ca) sx = ca / ia; else sy = ia / ca;
      gl.uniform2f(it.u('sc'), sx, sy); gl.uniform2f(it.u('of'), (1 - sx) / 2, (1 - sy) / 2);
      const t = now / 1000 - it.t0;
      gl.uniform1f(it.u('t'), t); gl.uniform1f(it.u('k'), state.prefs.livingStrength || 1);
      gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
      particles(it, W, H, t, dpr);
    };
    raf = requestAnimationFrame(frame);
  }
  function particles(it, W, H, t, dpr) {
    const c = it.pc.getContext('2d'), fx = it.fx, P = it.parts;
    c.clearRect(0, 0, W, H);
    const want = (fx.snow ? 70 : 0) + (fx.rain ? 90 : 0) + (fx.embers ? 26 : 0) + (fx.leaves ? 12 : 0) + (fx.fireflies ? 18 : 0) + (fx.dust ? 30 : 0) + (fx.bubbles ? 20 : 0);
    const kinds = []; ['snow', 'rain', 'embers', 'leaves', 'fireflies', 'dust', 'bubbles'].forEach(k => { if (fx[k]) kinds.push(k); });
    const R = () => Math.random();
    while (P.length < want && kinds.length) {
      const k = kinds[P.length % kinds.length];
      P.push({ k, x: R() * W, y: k === 'embers' || k === 'bubbles' ? H * (0.6 + R() * 0.4) : R() * H, s: R(), ph: R() * 6.28 });
    }
    for (const q of P) {
      if (q.k === 'snow') { q.y += (0.6 + q.s * 1.2) * dpr; q.x += Math.sin(t + q.ph) * 0.4 * dpr; c.fillStyle = 'rgba(255,255,255,.85)'; c.beginPath(); c.arc(q.x, q.y, (1 + q.s * 2) * dpr, 0, 6.28); c.fill(); }
      else if (q.k === 'rain') { q.y += (9 + q.s * 6) * dpr; q.x -= 1.5 * dpr; c.strokeStyle = 'rgba(210,225,240,.45)'; c.lineWidth = dpr; c.beginPath(); c.moveTo(q.x, q.y); c.lineTo(q.x + 3 * dpr, q.y - 14 * dpr); c.stroke(); }
      else if (q.k === 'embers') { q.y -= (0.5 + q.s) * dpr; q.x += Math.sin(t * 2 + q.ph) * 0.6 * dpr; const a = 0.5 + 0.5 * Math.sin(t * 5 + q.ph); c.fillStyle = `rgba(255,${140 + (q.s * 80) | 0},60,${a})`; c.beginPath(); c.arc(q.x, q.y, (0.8 + q.s * 1.4) * dpr, 0, 6.28); c.fill(); if (q.y < H * 0.2) q.y = H * (0.7 + R() * 0.3); }
      else if (q.k === 'leaves') { q.y += (0.7 + q.s * 0.8) * dpr; q.x += Math.sin(t * 0.8 + q.ph) * 1.2 * dpr; c.save(); c.translate(q.x, q.y); c.rotate(t + q.ph); c.fillStyle = `rgba(${180 + (q.s * 60) | 0},${90 + (q.s * 60) | 0},40,.8)`; c.beginPath(); c.ellipse(0, 0, 4 * dpr, 2 * dpr, 0, 0, 6.28); c.fill(); c.restore(); }
      else if (q.k === 'fireflies') { q.x += Math.sin(t * 0.7 + q.ph) * 0.5 * dpr; q.y += Math.cos(t * 0.5 + q.ph) * 0.4 * dpr; const a = Math.max(0, Math.sin(t * 1.6 + q.ph)); c.fillStyle = `rgba(230,255,140,${a})`; c.shadowColor = 'rgba(230,255,140,.9)'; c.shadowBlur = 8 * dpr; c.beginPath(); c.arc(q.x, q.y, 1.6 * dpr, 0, 6.28); c.fill(); c.shadowBlur = 0; }
      else if (q.k === 'dust') { q.x += (0.15 + Math.sin(t * 0.3 + q.ph) * 0.2) * dpr; q.y += Math.sin(t * 0.4 + q.ph) * 0.15 * dpr; const a = 0.25 + 0.25 * Math.sin(t + q.ph); c.fillStyle = `rgba(255,245,215,${a})`; c.beginPath(); c.arc(q.x, q.y, (0.6 + q.s) * dpr, 0, 6.28); c.fill(); }
      else if (q.k === 'bubbles') { q.y -= (0.8 + q.s) * dpr; q.x += Math.sin(t * 2 + q.ph) * 0.5 * dpr; c.strokeStyle = 'rgba(230,245,255,.6)'; c.lineWidth = dpr; c.beginPath(); c.arc(q.x, q.y, (2 + q.s * 3) * dpr, 0, 6.28); c.stroke(); if (q.y < 0) q.y = H; }
      if (q.y > H + 10) { q.y = -10; q.x = R() * W; } if (q.x < -20) q.x = W + 10; if (q.x > W + 20) q.x = -10;
    }
    if (fx.mist) {
      for (let i = 0; i < 3; i++) {
        const x = ((t * (8 + i * 5) * dpr + i * W * 0.4) % (W * 1.6)) - W * 0.3, y = H * (0.62 + i * 0.12);
        const g = c.createRadialGradient(x, y, 0, x, y, W * 0.45); g.addColorStop(0, 'rgba(235,238,235,.20)'); g.addColorStop(1, 'rgba(235,238,235,0)');
        c.fillStyle = g; c.fillRect(0, 0, W, H);
      }
    }
  }
  document.addEventListener('visibilitychange', () => { if (!document.hidden) pick(); });
  window.addEventListener('scroll', () => pick(), { passive: true, capture: true });
  return { attach, pick, stop, viewer(box, pic, words) { const vw = $('viewer'); if (!state.prefs.living) return; vw._live = { box, img: box.querySelector('img'), pic, fx: effectsFor(words), ratio: 1, parts: [], t0: performance.now() / 1000 }; pick(); }, closeViewer() { const vw = $('viewer'); vw._live = null; pick(); } };
})();


// ------------------------------------------------------------------ comic view
// The story as comic pages: one panel per turn, narration in caption boxes, a line of dialogue in a speech
// bubble, the player's action as a tag. Panel sizes follow the picture shape; turns without a picture
// become text panels. Living pictures run on the panel most in view.
function comicPanels(g) {
  const out = [];
  g.turns.forEach((t, i) => {
    const v = cur(t); if (!v || !v.narrative) return;
    const text = String(v.narrative).replace(/\s+/g, ' ').trim();
    const quotes = [...text.matchAll(/["“]([^"”]{3,140})["”]/g)].map(m => m[1].trim());
    const plain = text.replace(/["“][^"”]*["”]/g, '').replace(/\s+/g, ' ').trim();
    const sents = plain.match(/[^.!?]+[.!?]+/g) || [plain];
    let cap = ''; for (const s0 of sents) { if ((cap + s0).length > 150 && cap) break; cap += s0; }
    out.push({ t, v, i, cap: cap.trim(), say: quotes[0] || '', action: t.action || '', pic: v.pic && v.pic.status === 'done' && v.pic.file ? v.pic : null });
  });
  return out;
}
function comicPages(panels) {
  // 4 panel slots per page: a wide or tall picture takes a full row, square ones share a row
  const pages = []; let cur0 = [], slots = 0;
  panels.forEach(p => {
    const full = !p.pic || (p.pic.wide !== false && (state.world.shape || 'wide') === 'wide') ;
    const need = full ? 2 : 1;
    if (slots + need > 4) { pages.push(cur0); cur0 = []; slots = 0; }
    cur0.push(Object.assign(p, { full })); slots += need;
  });
  if (cur0.length) pages.push(cur0);
  return pages;
}
function panelHtml(p) {
  // keep faces clear: a head near the top moves the caption to the bottom and the bubble to the top
  const headTop = ((p.pic && p.pic.people) || []).some(b => b[1] < 0.3);
  const bubble = p.say ? `<div class="bubble${headTop ? ' top' : p.full ? '' : ' left'}">${esc(p.say)}</div>` : '';
  const act = p.action ? `<div class="act">${esc(p.action.length > 60 ? p.action.slice(0, 57) + '…' : p.action)}</div>` : '';
  if (!p.pic) return `<div class="panel text full"><div class="cap">${esc(p.cap)}</div></div>`;
  return `<div class="panel ${p.full ? 'full' : ''}" data-turn="${esc(p.t.id)}"><img src="${picUrl(p.pic.file)}" alt="">${p.cap ? `<div class="cap${headTop ? ' bottom' : ''}">${esc(p.cap)}</div>` : ''}${bubble}${act}</div>`;
}
function openComic() {
  const g = state.game; if (!g) return;
  $('comic-title').textContent = g.title || 'Comic';
  const panels = comicPanels(g);
  const pages = comicPages(panels);
  $('comic-pages').innerHTML = pages.length ? pages.map((pg, n) => `<div class="cpage">${pg.map(panelHtml).join('')}<div class="pno">${n + 1}</div></div>`).join('')
    : '<div class="comic-empty">No story yet. Play a few turns first.</div>';
  $('comic').classList.remove('hidden');
  $('comic-pages').onscroll = () => Living.pick();
  $('comic-pages').querySelectorAll('.panel[data-turn]').forEach(el => {
    const p = panels.find(x => x.t.id === el.dataset.turn); if (!p) return;
    const im = el.querySelector('img');
    const fit = () => { if (im.naturalWidth && !el.classList.contains('text')) el.style.aspectRatio = im.naturalWidth + ' / ' + im.naturalHeight; };
    if (im.complete) fit(); else im.addEventListener('load', fit, { once: true });
    Living.attach(el, p.pic, (p.v.tags || '') + ' ' + (p.v.narrative || '').slice(0, 600));
    im.onclick = () => openViewer(p.t);
  });
}
function printComic() {
  const g = state.game; if (!g) return;
  const pages = comicPages(comicPanels(g));
  const css = `body{margin:18px;font-family:sans-serif;background:#fff} h1{font-size:18pt;margin:0 0 10px}
    .cpage{border:3px solid #222;padding:6px;margin:0 0 14px;display:grid;grid-template-columns:1fr 1fr;gap:6px;page-break-after:always}
    .pno{grid-column:1/-1;text-align:right;font:700 8pt sans-serif;color:#888}
    .panel{position:relative;border:2.5px solid #222;overflow:hidden;background:#eee}.panel.full{grid-column:1/-1}
    .panel img{width:100%;display:block}.panel.text{padding:12px;background:#fff8e6}
    .cap{position:absolute;left:6px;top:6px;max-width:78%;background:#fff6cf;border:2px solid #222;padding:4px 7px;font:600 9pt/1.3 "Comic Sans MS",sans-serif}
    .panel.text .cap{position:static;max-width:100%}
    .act{position:absolute;left:6px;bottom:6px;background:#222;color:#fff;padding:3px 7px;font:700 8pt sans-serif}
    .bubble{position:absolute;right:8px;bottom:14px;max-width:64%;background:#fff;border:2px solid #222;border-radius:16px;padding:5px 9px;font:600 9pt/1.3 "Comic Sans MS",sans-serif}
    .bubble.left{right:auto;left:8px;bottom:auto;top:46%}.bubble.top{bottom:auto;top:8px}.cap.bottom{top:auto;bottom:30px}`;
  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><style>${css}</style></head><body><h1>${esc(g.title)}</h1>` +
    pages.map((pg, n) => `<div class="cpage">${pg.map(panelHtml).join('')}<div class="pno">${n + 1}</div></div>`).join('') + '</body></html>';
  if (NATIVE) NATIVE.printStory(g.title + ' (comic)', html); else toast('PDF only works on the phone');
}
