// Infinite Worlds Clone - Text Only
// Core state
let state = {
  screen: 'home',
  worlds: [],
  currentWorld: null,
  currentGame: null, // { worldId, character, turns: [], turnNumber, summary }
  storytellerMode: false,
  model: 'Mock Storyteller'
};

// Example worlds
const exampleWorlds = [
  {
    id: 'ex1',
    title: 'Seabreeze Café',
    description: 'You inherit a small café in a quiet coastal town. Help the locals, uncover secrets, and decide the café’s fate.',
    prompt: 'A cozy coastal café mystery. Player is the new owner. NPCs: Dylan the handyman, Mrs. Jenkins the previous owner’s friend, mysterious regulars. Goals: restore the café, solve the mystery of the previous owner’s disappearance.',
    character: 'Alex'
  },
  {
    id: 'ex2',
    title: 'Last Train Home',
    description: 'You conduct the last train. Get the passengers home. A station appears where the tracks should end.',
    prompt: 'Sci-fi/mystery. Player is the conductor of a late-night train. Something is wrong with the tracks. Passengers have secrets. Goal: get everyone home safely or discover the truth.',
    character: 'Conductor'
  },
  {
    id: 'ex3',
    title: 'Dragon’s Toll',
    description: 'A dragon guards the only bridge. Its toll: one happy memory. Pay or take the long way?',
    prompt: 'High fantasy. Player is a traveler. A ancient dragon demands a happy memory as toll. Consequences for paying or refusing. Other paths exist but are dangerous.',
    character: 'Traveler'
  },
  {
    id: 'ex4',
    title: 'Powerthief',
    description: 'You can steal one power from anyone you touch — but it has a cost.',
    prompt: 'Urban fantasy. Player has the ability to temporarily steal abilities by touch. Each theft has consequences. Goal: survive and decide how to use the power.',
    character: 'Kai'
  }
];

// Load from localStorage
function loadData() {
  const saved = localStorage.getItem('iw-worlds');
  if (saved) state.worlds = JSON.parse(saved);
  else state.worlds = [...exampleWorlds];
  const savedGame = localStorage.getItem('iw-current-game');
  if (savedGame) state.currentGame = JSON.parse(savedGame);
}

function saveWorlds() {
  localStorage.setItem('iw-worlds', JSON.stringify(state.worlds));
}

function saveCurrentGame() {
  if (state.currentGame) localStorage.setItem('iw-current-game', JSON.stringify(state.currentGame));
}

// Navigation
function showScreen(id) {
  document.querySelectorAll('.screen').forEach(s => s.classList.remove('active'));
  document.getElementById(id).classList.add('active');
  state.screen = id;
  if (id === 'world-browser') renderWorldList();
}

// World list
function renderWorldList(tab = 'examples') {
  const list = document.getElementById('world-list');
  list.innerHTML = '';
  const worlds = tab === 'examples' ? exampleWorlds : state.worlds.filter(w => !w.id.startsWith('ex'));
  if (worlds.length === 0) {
    list.innerHTML = '<p style="color:var(--muted);padding:20px;">No worlds yet. Create one!</p>';
    return;
  }
  worlds.forEach(w => {
    const card = document.createElement('div');
    card.className = 'world-card';
    card.innerHTML = `<h3>${w.title}</h3><p>${w.description}</p>`;
    card.onclick = () => startGame(w);
    list.appendChild(card);
  });
}

// Start game
function startGame(world) {
  state.currentWorld = world;
  state.currentGame = {
    worldId: world.id,
    character: world.character || 'You',
    turns: [],
    turnNumber: 1,
    summary: ''
  };
  // Opening turn
  const opening = generateOpening(world);
  state.currentGame.turns.push(opening);
  showScreen('game-screen');
  renderGame();
  saveCurrentGame();
}

function generateOpening(world) {
  return {
    action: null,
    narrative: `You find yourself in ${world.title}. ${world.description}\n\nThe air feels charged with possibility. What do you do?`,
    suggestions: [
      'Look around carefully',
      'Introduce yourself to someone nearby',
      'Check your belongings'
    ],
    secret: 'Opening scene generated.'
  };
}

// Mock AI turn generation (replace this function with real API call)
async function generateTurn(action, storytellerNote = '') {
  // Simulate delay
  await new Promise(r => setTimeout(r, 800 + Math.random() * 700));

  const world = state.currentWorld;
  const history = state.currentGame.turns.slice(-4).map(t => t.narrative).join(' ');
  
  // Simple but varied mock responses based on keywords
  const lower = (action + ' ' + storytellerNote).toLowerCase();
  let narrative = '';
  let suggestions = [];

  if (lower.includes('look') || lower.includes('examine') || lower.includes('search')) {
    narrative = `You take a moment to carefully observe your surroundings. Details emerge that you hadn’t noticed before — a half-hidden door, an unusual mark on the wall, the way the light catches something metallic in the corner.\n\nWhatever you choose next will matter.`;
    suggestions = ['Investigate the mark', 'Open the hidden door', 'Call out to see if anyone is there'];
  } else if (lower.includes('talk') || lower.includes('speak') || lower.includes('ask') || lower.includes('say')) {
    narrative = `You speak up. The person nearby turns toward you, expression shifting as they process your words. Their response is measured, revealing just enough to keep you curious while holding something back.\n\n“Interesting,” they say. “Most people don’t ask that.”`;
    suggestions = ['Press for more details', 'Change the subject', 'Offer something in return for information'];
  } else if (lower.includes('fight') || lower.includes('attack') || lower.includes('run') || lower.includes('flee')) {
    narrative = `You act on instinct. The situation escalates quickly — adrenaline surges as consequences ripple outward. Success is not guaranteed, and the world pushes back.`;
    suggestions = ['Double down', 'Look for an exit', 'Try to de-escalate'];
  } else {
    // Generic creative response
    const responses = [
      `Your action sends ripples through the scene. ${world.title} reacts in unexpected ways. New possibilities open while old ones close.`,
      `The world acknowledges what you just did. Somewhere, something important shifts — a relationship, a locked door, a secret that was waiting for exactly this moment.`,
      `You commit to the choice. The narrative bends around your will, though not always in the direction you expected.`
    ];
    narrative = responses[Math.floor(Math.random() * responses.length)];
    suggestions = [
      'Continue in the same direction',
      'Try a completely different approach',
      'Take a moment to reflect on what just happened'
    ];
  }

  if (storytellerNote) {
    narrative += `\n\n[Storyteller note applied: ${storytellerNote}]`;
  }

  return {
    action,
    narrative,
    suggestions,
    secret: storytellerNote || 'No special notes.'
  };
}

function renderGame() {
  const game = state.currentGame;
  const world = state.currentWorld;
  document.getElementById('game-title').textContent = `${world.title} — ${game.character}, turn ${game.turnNumber}`;

  const history = document.getElementById('story-history');
  history.innerHTML = '';
  game.turns.forEach((turn, i) => {
    const entry = document.createElement('div');
    entry.className = 'story-entry';
    if (turn.action) {
      entry.innerHTML = `<div class="action">→ ${turn.action}</div><div class="narrative">${turn.narrative}</div>`;
    } else {
      entry.innerHTML = `<div class="narrative">${turn.narrative}</div>`;
    }
    history.appendChild(entry);
  });
  history.scrollTop = history.scrollHeight;

  // Suggestions
  const last = game.turns[game.turns.length - 1];
  const sugDiv = document.getElementById('suggested-actions');
  sugDiv.innerHTML = '';
  if (last.suggestions) {
    last.suggestions.forEach(s => {
      const btn = document.createElement('button');
      btn.textContent = '→ ' + s;
      btn.onclick = () => {
        document.getElementById('action-input').value = s;
      };
      sugDiv.appendChild(btn);
    });
  }

  document.getElementById('storyteller-input-wrapper').classList.toggle('hidden', !state.storytellerMode);
  document.getElementById('storyteller-status').textContent = state.storytellerMode ? 'On' : 'Off';
  document.getElementById('model-name').textContent = state.model;
}

// Event listeners
document.addEventListener('DOMContentLoaded', () => {
  loadData();

  document.getElementById('play-now-btn').onclick = () => showScreen('world-browser');

  document.querySelectorAll('.back-btn').forEach(btn => {
    btn.onclick = () => showScreen(btn.dataset.target);
  });

  document.querySelectorAll('.tab').forEach(tab => {
    tab.onclick = () => {
      document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
      tab.classList.add('active');
      renderWorldList(tab.dataset.tab);
    };
  });

  document.getElementById('create-world-btn').onclick = () => {
    document.getElementById('create-modal').classList.remove('hidden');
  };

  document.querySelectorAll('[data-close]').forEach(btn => {
    btn.onclick = () => document.getElementById(btn.dataset.close).classList.add('hidden');
  });

  document.getElementById('generate-world-btn').onclick = () => {
    const title = document.getElementById('world-title').value.trim() || 'Untitled World';
    const prompt = document.getElementById('world-prompt').value.trim() || 'A mysterious adventure awaits.';
    const newWorld = {
      id: 'user-' + Date.now(),
      title,
      description: prompt.slice(0, 120) + (prompt.length > 120 ? '...' : ''),
      prompt,
      character: 'You'
    };
    state.worlds.push(newWorld);
    saveWorlds();
    document.getElementById('create-modal').classList.add('hidden');
    document.getElementById('world-title').value = '';
    document.getElementById('world-prompt').value = '';
    renderWorldList('yours');
    document.querySelector('.tab[data-tab="yours"]').click();
  };

  // Game actions
  document.getElementById('take-action-btn').onclick = async () => {
    const action = document.getElementById('action-input').value.trim();
    if (!action) return;
    const note = document.getElementById('storyteller-input').value.trim();
    document.getElementById('action-input').value = '';
    document.getElementById('storyteller-input').value = '';
    document.getElementById('take-action-btn').disabled = true;
    document.getElementById('take-action-btn').textContent = 'Generating...';

    const turn = await generateTurn(action, note);
    state.currentGame.turns.push(turn);
    state.currentGame.turnNumber++;
    saveCurrentGame();
    renderGame();

    document.getElementById('take-action-btn').disabled = false;
    document.getElementById('take-action-btn').textContent = '→ Take action';
  };

  document.getElementById('menu-btn').onclick = () => {
    document.getElementById('game-menu').classList.remove('hidden');
  };

  document.querySelectorAll('#game-menu button[data-action]').forEach(btn => {
    btn.onclick = () => {
      const action = btn.dataset.action;
      document.getElementById('game-menu').classList.add('hidden');
      if (action === 'new-adventure') showScreen('world-browser');
      if (action === 'create') {
        showScreen('world-browser');
        document.getElementById('create-modal').classList.remove('hidden');
      }
      if (action === 'save') {
        saveCurrentGame();
        alert('Game saved locally!');
      }
      if (action === 'load') {
        const saved = localStorage.getItem('iw-current-game');
        if (saved) {
          state.currentGame = JSON.parse(saved);
          const w = [...exampleWorlds, ...state.worlds].find(x => x.id === state.currentGame.worldId);
          if (w) state.currentWorld = w;
          showScreen('game-screen');
          renderGame();
        }
      }
      if (action === 'restart') {
        if (confirm('Restart this adventure? Progress will be lost.')) {
          startGame(state.currentWorld);
        }
      }
      if (action === 'storyteller') {
        state.storytellerMode = !state.storytellerMode;
        renderGame();
      }
      if (action === 'model') {
        const models = ['Mock Storyteller', 'Creative Mode', 'Concise Mode'];
        const next = models[(models.indexOf(state.model) + 1) % models.length];
        state.model = next;
        renderGame();
      }
      if (action === 'download') {
        const text = state.currentGame.turns.map(t => (t.action ? `Action: ${t.action}\n` : '') + t.narrative).join('\n\n---\n\n');
        const blob = new Blob([text], { type: 'text/plain' });
        const a = document.createElement('a');
        a.href = URL.createObjectURL(blob);
        a.download = `${state.currentWorld.title}-story.txt`;
        a.click();
      }
    };
  });

  document.getElementById('prev-turn-btn').onclick = () => {
    if (state.currentGame.turns.length > 1) {
      state.currentGame.turns.pop();
      state.currentGame.turnNumber--;
      saveCurrentGame();
      renderGame();
    }
  };

  document.getElementById('regen-btn').onclick = async () => {
    if (state.currentGame.turns.length < 2) return;
    const lastAction = state.currentGame.turns[state.currentGame.turns.length - 1].action;
    state.currentGame.turns.pop();
    state.currentGame.turnNumber--;
    document.getElementById('action-input').value = lastAction || '';
    // Trigger regeneration by simulating take action if there's an action
    if (lastAction) {
      document.getElementById('take-action-btn').click();
    }
  };

  // Enter to submit
  document.getElementById('action-input').addEventListener('keydown', e => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      document.getElementById('take-action-btn').click();
    }
  });
});

// ========== Image Generation Hook (Android) ==========
// Called after each turn if you want to generate an image.
// Wire this up once your models are ready.
function tryGenerateImage(narrative) {
  if (window.AndroidImageGen && typeof AndroidImageGen.generateImage === 'function') {
    // Simple prompt: take the first sentence or a short summary of the scene
    const prompt = narrative.split('\n')[0].slice(0, 200);
    const dataUrl = AndroidImageGen.generateImage(prompt);
    if (dataUrl) {
      const placeholder = document.querySelector('.image-placeholder');
      if (placeholder) {
        placeholder.innerHTML = `<img src="${dataUrl}" style="width:100%; height:100%; object-fit:cover; border-radius:12px;">`;
      }
      const subject = document.getElementById('image-subject');
      if (subject) subject.textContent = 'Generated scene';
    }
  }
}

// Example: call this at the end of the take-action flow (inside the click handler after renderGame())
// tryGenerateImage(turn.narrative);
