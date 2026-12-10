# Infinite Worlds Clone (Text-Only)

A browser-based clone of the core Infinite Worlds experience: AI-powered text adventures with world creation and free-form actions.

**No image generation yet** — the right panel is a placeholder. You can add it yourself.

## How to Run

1. Open `index.html` in any modern browser (double-click or serve with any static server).
2. Everything runs client-side. Worlds and games are saved in `localStorage`.

## Features Included

- Landing page matching the Infinite Worlds vibe
- World browser (example worlds + your custom worlds)
- Create your own world from a short prompt
- Full gameplay loop: type any action → story continues
- Suggested actions
- Storyteller mode (extra instruction box)
- Save / Load / Restart
- Previous turn / Regenerate
- Download story as text
- Responsive layout

## How to Add Real AI (replace the mock)

In `app.js`, find the function:

```js
async function generateTurn(action, storytellerNote = '') { ... }
```

Replace the body with a real API call. Example structure for OpenAI / Claude / any LLM:

```js
async function generateTurn(action, storytellerNote = '') {
  const world = state.currentWorld;
  const recent = state.currentGame.turns.slice(-5)
    .map(t => (t.action ? `Player: ${t.action}\n` : '') + t.narrative)
    .join('\n\n');

  const system = `You are the storyteller for an interactive fiction game.
World: ${world.title}
Instructions: ${world.prompt}
Keep responses vivid, 2-4 paragraphs. End with 3 short suggested actions.`;

  const user = `Recent story:\n${recent}\n\nPlayer action: ${action}
${storytellerNote ? 'Storyteller direction: ' + storytellerNote : ''}

Continue the story.`;

  // Your fetch call here (OpenAI, Anthropic, OpenRouter, local Ollama, etc.)
  const response = await fetch('https://api.example.com/v1/chat/completions', {
    method: 'POST',
    headers: { 'Authorization': 'Bearer YOUR_KEY', 'Content-Type': 'application/json' },
    body: JSON.stringify({
      model: 'your-model',
      messages: [
        { role: 'system', content: system },
        { role: 'user', content: user }
      ]
    })
  });
  const data = await response.json();
  const text = data.choices[0].message.content;

  // Parse suggestions if the model includes them, or generate separately
  return {
    action,
    narrative: text,
    suggestions: ['Look around', 'Talk to someone', 'Try something bold'],
    secret: ''
  };
}
```

## How to Add Image Generation

In the game screen the right panel is a placeholder. 

1. In `renderGame()` (or after generating a turn), call your image API with a prompt built from the latest narrative.
2. Replace the content of `.image-placeholder` with an `<img>` tag.

Example hook:

```js
async function generateImage(prompt) {
  // Your image gen call (Flux, SDXL, DALL·E, etc.)
  const imgUrl = await yourImageApi(prompt);
  document.querySelector('.image-placeholder').innerHTML = `<img src="${imgUrl}" style="width:100%;border-radius:12px;">`;
}
```

Call it at the end of the take-action flow with a short scene description extracted from the narrative.

## Notes

- This is a faithful UI/UX clone of the public Infinite Worlds experience, without the backend, credits system, or image generation.
- All data stays in the browser.
- Expand world editing, tracked items, community sharing, etc. as needed.

Enjoy building on it!
