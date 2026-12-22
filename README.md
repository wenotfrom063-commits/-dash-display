# Dash display

A landscape home display for an Android phone: big clock, weather with a matching animated background, calendar ("Up next"), and a "Hey Dash" voice assistant powered by Gemini.

## Install
On the phone, open the latest APK:
`https://github.com/wenotfrom063-commits/-dash-display/releases/latest/download/dash.apk`

Then in Dash: ⚙ (top right) → paste your Gemini API key → Save → Choose Home app → Dash.

## How it works
- Weather: Open-Meteo (no key)
- Calendar: the phone's own calendar
- Wake word: Vosk, offline on the phone (voice model downloads once, about 40 MB)
- Questions: Android speech recognition → Gemini API → text-to-speech

Every push to `main` builds a new APK in GitHub Actions and publishes it as the latest release.
