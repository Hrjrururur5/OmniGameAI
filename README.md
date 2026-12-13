# OmniGame AI Overlay (No-ADB Android Overlay)

Clean, open-source floating AI game assistant for Android (API 26–35, zero ADB, zero root).

## Features
- **Auto-Popup Menu:** Accessibility Service detects when you open any selected game (Chess Bots, Spaceflight Simulator, WorldBox, TABS, Polytopia, Super Auto Pets, or any installed app) and pops up the draggable floating AI bubble & HUD—automatically hiding and pausing when you leave the game.
- **Universal Vision API Providers:** Google Gemini, OpenRouter (100+ free/paid vision models), OpenAI, Groq, Anthropic Claude, or any Custom OpenAI-compatible endpoint (Ollama/LM Studio/Together).
- **Two Built-in Modes:**
  - **Chess Bot Mode (Play Bots / Practice):** Auto-detects the 8×8 checkerboard, waits locally for bot replies via pixel-diff, plays legal UCI moves, and streams Grandmaster commentary.
  - **Universal Game Mode:** Custom goal/mission prompt + Advise-Only HUD or No-ADB Auto-Tap (`tap`, `hold`, `swipe`) via Android Accessibility gestures.
