# Flash (formerly Dash): bugs and fixes

One place for every problem found so far and what was done about it.

## Fixed

| # | Problem | Cause | Fix |
|---|---|---|---|
| 1 | "This model is currently experiencing high demand" | Google's main Gemini model was overloaded | Falls back to other Gemini models automatically |
| 2 | Same calendar event shown 3 times | Event exists in several holiday calendars | Duplicates (same title + start) shown once |
| 3 | Moon hidden behind the calendar card | Sun/moon drawn at the far right | Moved into the gap beside the clock |
| 4 | Couldn't hold a conversation | Each question sent alone, no memory; wake word needed every sentence; answers capped at 1–3 sentences | Remembers the last 8 exchanges (resets after 3 min quiet); follow-ups without "Hey Dash"; longer answers; Google Search for current info |
| 5 | "Speech error (11)" | Google's speech service disconnects, usually grabbing the mic too soon after the wake-word listener | Longer hand-over delay; auto-retry up to 3 times; switches to on-device recognizer |
| 6 | Could get stuck on "Thinking…" | Answer arrived while the screen was paused, state never reset | Resets to idle |
| 7 | Alarms/timers didn't ring while Settings was open | Clock ticked only on the main screen | Ticks from the app itself every second |

## Phone setup that prevents problems

- Play Store: update **Google** and **Speech Recognition & Synthesis from Google**
- Settings → Voice input → **Google**; download **English (India)** for offline speech
- Flash ⚙ → set Dash as **Home app**; keep the phone **on the charger**
- Music card: ⚙ → Show music playing → enable Flash (allow restricted settings first if Android blocks it)

## How to report a new problem

Open Flash ⚙ and scroll to **Recent problems**. It lists the last errors with times. Screenshot that and send it.

## Known limits (not bugs)

- Music card only shows music playing **on this phone**, not on another device.
- Alarms only ring while Flash is on screen (it is, when set as Home app).
- Wake word works best in a quiet room; with music playing from the same phone it may miss you.
