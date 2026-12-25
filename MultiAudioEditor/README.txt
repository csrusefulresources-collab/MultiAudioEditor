Multi Audio Editor v1.2
Kotlin + Jetpack Compose (Material 3), minSdk 24, compileSdk 34
AGP 8.5.2, Kotlin 2.0.20, Gradle 8.9, JDK 17.

Step 1: Home, Settings (Typing/Marker), multi import (max 4), list, tap-to-select.
Step 2: Selection screen (Marker + Typing), playback (Play/Pause, +-10s), Edit panel
        (Trim, Delete, Copy, Cut, Paste, Echo presets + Custom, stereo), Save (WAV).
Step 3 (v0.3): Selection "Save" returns to Home; import progress bar with %;
        empty-list heading removed; Home "Save" button (appears after editing) exports WAV.
Step 4 (v0.4): Effects menu (Echo, Reverb presets, Mix), Play 1/2/3/Stop, effects + mix only on the
        selected part (preview + apply), volume sliders -40..100, music loop/start point. Save = whole audio.
Step 5 (v0.5): focused windows + back stack, fast preview, save progress %, Jieshuo/TalkBack support,
        English messages, Mix (music = bed, audio over it at Start Marker), live volume sliders, Audio Ducking,
        Play Mode combo, Undo/Redo, close audio (long press), export settings (WAV, FLAC, M4A, AAC, OGG/Opus),
        ask-before-saving + default folder, APK error log. minSdk 26.
Step 6 (v0.6): real MP3 export (own encoder, MPEG-1/2/2.5), Selection All button, Copy/Paste popups,
        music on the selected part, volume curve -50..100 (-50 = mute), voice-activity Audio Ducking + more presets,
        focused Echo/Reverb controls with Preview and Save, Save dialog with progress and Cancel.
Step 7 (v0.7): Silence Level for Audio Ducking, volume curve with default 50 (double-tap resets) and true mute at -50,
        distinct Reverb presets with fine-tune sliders, real combo boxes for screen readers, return to Home after any applied action.
Step 8 (v0.8): speech-activity ducking (distinct presets, live rebuild), Mix without ducking, live low-latency preview with ramped gains,
        reverb rebuilt (Room/Hall/Mountain/Cave with echo loop, full fine-tune controls, type combo with Room default),
        clean Short Echo and ping-pong Stereo Echo (Medium Echo unchanged).
Step 9 (v0.9): clearer reverb (diffused tail, cleaned lows/highs, soft limiter), Fast / Fast Fading names swapped,
        long audios import at a size that fits memory (streamed, no extra copy), exact marker positions,
        Replace + Paste as Selection, Save of a selected part without editing.
Step 10 (v0.10): reverb rebuilt and calibrated per space (room / hall / mountain echoes / cave) with clip protection,
        Echo modes in one combo box, Telephonic Effect (Old, Modern, HD, Mobile, Walkie-Talkie),
        music start marker mode (Cut Previous Music / Set Music Start Marker) and exact preview start,
        Replace button on the Edit screen, APK Error Log now also records actions, effect settings and results (with Share).
Step 11 (v0.11): Save button asks "Save Full Audio" or "Save Selected Part" (then folder picker if Ask before saving is on,
        else the default folder). Home buttons: Selection | Edit | Effects, and Recorder | Play 1 | Play 2 | Play 3 | Stop | Settings.
        New Recorder screen: source combo (Microphone / Internal Recording / Both), "Use Live Recording" (Both only):
        Choose background music, Music Mode (Audio Ducking / Mixing), music start / cut point / repeat, Start,
        Pause / Resume / Stop, then Play Preview, Save or Discard. Real-time ducking and mixing are heard in the headset
        and recorded. Uses a foreground service (microphone + media projection) and the Settings export quality.
        Internal recording needs Android 10+ and records only media/game/unknown audio (no TalkBack speech).
Step 12 (v1.2): Batch Audio Converter (Home > Convert: Choose by Internal Storage / SD Card, search, sort, max 5 folders, List,
        format / sample rate / bitrate / overwrite, batches, progress, Cancel, notification Stop, background service),
        Fade In / Fade Out effects with presets and sliders, Fade In / Fade Out sliders for Audio Ducking (Mix and live recording),
        Undo / Redo hidden until there is history, Play modes (Selection restarts from the selection start, Continue from the End Marker,
        Beginning), no extra symbols on Rewind / Fast Forward, save no longer freezes (progress throttled),
        Internal Recording fixed (non-blocking read, Stop works), screen reader voice kept out of recordings,
        Listen Your Audio During Recording toggle, live recording uses the Effects-style layout with music timeline.

Step 13 (v1.3)
- Converter: SD Card entry only when an SD card exists; "Choose Files Only" (system picker); no Select All/Clear All on the
  main storage screen; every folder has a checkbox and opens on tap; Done works like folder selection.
- Merge (Home, right of Convert): list with Move / Remove / Close (long-press and screen-reader Actions), optional
  Fade In / Fade Out presets, progress like Convert, result dialog with player.
- Player dialogs: selected-audios list, finished conversions, finished merge.
- Bit Rate / Sample Rate combos swapped; bitrates and rates limited to what each format really supports.
- Faster conversion: parallel MP3 encoding, no batch barrier, up to 4 workers, faster decoder copy.
- Internal recording: no more dropped samples (FIFO); Listen toggle set before start is applied at start.
- Ducking presets recalibrated (dB-style values) and noise-floor aware threshold, so music always returns.

Step 14 (v1.4)
- Convert: "Use only for conversion" (format only, original sample rate, 128 kbps); converting-only layout while running;
  Close on the result dialog hides the converted audios; Share and Delete in the result dialog; works without a
  Default Storage Location (saves to Music/Multi Audio Editor).
- Merge: "Use only for merging" (no sample rate / fade options); same converting layout, result dialog, Share / Delete.
- Import: all audios are imported at once; only the import dialog is shown (name(s), progress bar, Cancel).
- Recovery: audios, selection, position and actions are kept in the private folder (Settings > History controls how long);
  after reopening the app: Recover / Discard (Discard asks for confirmation).
- Settings: Fast Forward / Rewind duration presets + Custom (hour, minute, second, millisecond); Remember history.
- Effects: new Sensor effect (Beep, Tone, Static, Clipboard, Overwrite with clipboard, Gibberish); Echo, Reverb and
  Audio Ducking use text boxes with step buttons; new presets Fast Fading, Stereo echoes, Short stereo echoes.

Step 15 (v1.5)
- Audio Ducking: music no longer pumps up and down while the voice is continuous. Pauses must last at least 250 ms plus
  "Silence allowed" (GoldWave adds it to the fade times), slower level follower, wider hysteresis, short gaps are filled.
  Same logic in live recording ducking. Fade volume and Voice volume controls removed (depth comes from the preset).
- Numeric choice lists (drop-down next to - / +) for Fade out, Fade in, Silence level, Silence allowed (0.1, 0.15, ...),
  and a volume list for Fade In / Fade Out.
- Sensor: Beep has a "Beep quality" combo (Low 500 Hz, Medium 1000 Hz, High 2000 Hz). More censor presets: append a
  SensorPreset to the PRESETS list in ui/SensorScreen.kt.
- Effects > Add Loop in Audio: Choose Loop 1 to 10 or Custom (repeats of the selected part), Preview, Save.
- Settings > View Recent Files > Recent Files: edited / imported / discarded audios with Play, Import, Delete, Share.
  Discard in the recovery dialog now keeps the audio in Recent Files (it only leaves the recovery prompt).
- Reverb: new type "Studio and Special Spaces" (Vocal Booth, Small Studio, Bathroom, Chamber, Plate, Church, Cathedral,
  Tunnel, Stadium). No library added, so the APK size stays the same.

Step 16 (v1.6)
- Effects (Echo, Reverb, Sensor, Loop ...): Save now converts only the SELECTED part to stereo (not the whole audio), so long
  audios no longer run out of memory. If a long mono audio cannot become stereo in memory, the effect is saved in mono and a
  note says so.
- Convert and Merge: audios that do not fit in memory (long audios, 100 MB files, many audios) are decoded into a temporary
  file in the private cache and encoded from there (MP3 in rounds of ~5 minutes, other formats streamed). Only free
  storage limits the length now. The temporary file is deleted afterwards.
- Selection screen: Undo / Redo buttons below Save.
- Audio Ducking: Fast Fading fade out / fade in are 0.10 s (was 0.20 s).
- Recent Files button moved from Settings to the right of "Multiple Import Audios" on Home (Settings keeps the
  "View Recent Files" checkbox, on by default).

Step 17 (v1.7)
- Selection: Undo button removed from the Selection menu. Home: Undo / Redo are disabled with 0 steps and active from 1 step.
  Save in Selection is an Undo step (the previous selection comes back with Undo). Undo / Redo steps (last 5 each) are kept
  in the private library and are back after Recover.
- Markers: heading left, time next to it, "Move Start to Beginning" / "Move Finish to End" on the right; the time is a polite
  live region so millisecond changes are announced.
- Play mode combo: new "Play Normal Audio" (ignores the selection). Selection mode: Play continues from the playhead
  (after an End marker nudge it plays the last 3 seconds), rewind / fast forward at the end of the selection stop cleanly
  instead of going silent.
- Effects: Playback Speed 0.5x - 4.0x (WSOLA, pitch kept), Volume (combo, text box, slider; selected part or whole audio),
  Sensor: Quiet buzz, Siren, Mute. Echo delay 0.01 - 10 s with a 0.1 s list, volume / feedback down to -100 dB, Reverb decay
  up to 10 s with lists.
- Ducking: pauses of about 120 ms (plus Silence allowed) already let the music come back.
- Import limit 10, the imported audio is selected at once.
- Merge: the chosen sample rate is applied in "Use only for merging" mode too; bitrate fitted to the rate (8000 Hz = smaller).
- Recent Files keeps and lists every opened audio (also those still open, marked "Open in the editor").
