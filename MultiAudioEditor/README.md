
## Step 18 (v1.8)
- Recording: when the phone reports two or more built-in microphones the recorder captures real stereo (falls back to mono otherwise); live recording is stereo too.
- Effects > Stereo Converter: Low / Medium / High / Custom level; applies to the selected part (mono becomes stereo).
- Echo "increase" has a 1-10 list.
- Effects > Add to Split collects parts; Save offers Save Selected Audio, Save Full Audio, Save Split Audio (parts merged into one file).
- Converter: "Video to Audio Converter" switch lists videos (same browser / Choose Files Only) and converts their audio track.
- Very long mono audio: the stereo effect result is written to Music/Multi Audio Editor as <name>_stereo.wav instead of being lost to the mono fallback.

## Step 19 (v1.9)
- Share: "Multi Audio Editor" appears in the share sheet for audio and video (WhatsApp etc.). A dialog "Import your audio in Multi Editor" (Cancel / OK) imports it; a video is imported as its audio track.
- Multiple Import Audios also accepts video files (audio extracted automatically).
- Save: "Save Split Audio" only exists while the split list has parts. It offers "Save as One Audio" and "Split Audio Part by Part" (one file per part, _part01, _part02 ... in the chosen / default folder).
- Live ducking (Recorder) now has the same controls as Effects > Audio Ducking: preset, Fade out, Fade in, Silence level (dB), Silence allowed.
- Settings: "Require hands-free during live recording". ON = a headset is needed to start. OFF = records without one; the music and voice are then not played aloud (only mixed into the file) so there is no doubling or echo.

## Step 20 (v2.0)
- Live Recording voice effects: Echo (level, delay, repeats), Reverb (all reverb types + level) and Telephonic, set up before Start and changeable while recording. Quick toggles "On/Off Reverb | Echo | Telephonic" are pinned at the bottom of the running recording (same order as Back / Home / Overview). Routing: Reverb switches Echo off, Telephonic switches Echo off, Echo stays active when switched on. They run together with Mixing or Ducking.
- Music monitoring fix: the music is always played to the user. Without a headset the microphone uses the phone's echo canceller (voice-communication source, AEC and noise suppressor) plus a leak gate, so the speaker music is not recorded a second time.
- Effects > Sound Effects: 17 categories (A-Z), each with several stereo effects (A-Z), generated inside the app. Select an effect: Play Effect, Apply To (Apply and Stop Audio, or Apply During Audio with Effect Volume). Long press applies it at once with the last saved volume. During recording the effects are layered into the recording.
- Placement: selection > playing position (when layered during audio) > Start Marker. The effect is mixed over the audio.
- Reverb: new "Professional Reverb Types" and "Reverb Library (Venues and Spaces)".
- Sensor: more presets for Beep, Quiet Buzz and Tune (Tone), all sorted A-Z.
- The Effects menu is sorted A-Z.

## Step 21 (v2.1)
- Sound Effects: tapping an effect opens its own window with Play, Apply and Close. Real recordings are supported: put audio files in Music/Multi Audio Editor/Sound Effects/<Category>/ (or app/src/main/assets/soundfx/<Category>/). A category with real files shows only those (stereo kept); other categories still show the app's generated sounds.
- Live recording: Music mode is Mixing, Ducking or Off. Off hides the whole music layout; only Echo / Reverb / Telephonic (Off/On) remain. Echo On shows the same layout as Effects > Echo (preset, echoes, delay, volume, feedback, stereo). Microphone-only recording can use the live effects too (an effect that is on at Start).
- Sound effects were removed from live recording (they disturbed the recording).
- Pause/Resume and Stop (and the Reverb / Echo / Telephonic toggles) are pinned at the bottom of the recording screen, so they never disappear.

## Step 22 (v2.2)
- Effects never go beyond the selected part: a result that is longer than the selection (echo / reverb tail, long sound effect) is cut at the End Marker with a very short fade. A Sound Effect is also limited to an existing selection after an earlier edit.
- Live Ducking fix (Redmi Note / Infinix Hot and other phones with dual microphones): the voice detector now removes DC offset and rumble, subtracts the music that comes back into the microphone, keeps its threshold above the measured microphone noise, and needs about 60 ms of real voice before the music is ducked. A silent room no longer ducks the music.
- Merge: Format, Bitrate and Sample Rate combo boxes (left to right) in the Merge screen; the merged audio is encoded exactly in these.
- View Recent Files in Merge and in Convert: each lists only the audios chosen (imported) in that tool and the audios it produced (Play / Share / Remove, Clear All with confirmation). It follows Settings > View Recent Files and the history settings. The main Recent Files has Clear All (with confirmation; audios open in the editor stay; it also clears the Convert and Merge lists).
- Main Recent Files: Import asks "Do you want to import this audio?" (Cancel / OK) and then shows the import progress dialog with Cancel. Recovery: Recover asks "Do you want to recover this audio?" (Cancel / OK), then shows the progress dialog (Cancel puts the audios back into the recovery prompt).
- Live recording Start Marker mode (same as Mix / Ducking): "Cut Previous Music" (music starts at the marker together with the recording) or "Set Music Start Marker" (the music plays from its beginning, only the music is recorded until the marker and the voice is recorded from the marker). The recording screen announces the lead-in.
- Live recording: choosing music shows its name, a progress bar with percentage and Cancel.
- Settings > Home Screen: every Home button can be switched on or off (Settings is always shown). Long press a button (or the Actions menu of a screen reader) > Move > Move to Position 1, 2, 3 ... the other buttons shift on. A Move button next to each switch in Settings does the same. "Show All Buttons and Reset Order" restores everything.
- Recording with source Both: a live recording (Both + live music) needs no screen-capture permission any more, so there is no "Entire screen / A single app" dialog and Start begins the recording at once. Without live music the dialog is still used; if the permission or the shared app is lost the recording goes on with the microphone, and a Start that was not taken over by the recorder service is retried once.

## Step 23 (v2.3)
- Effects: new Flanger, Chorus and Crystallize Audio (menu is alphabetical). Each has a preset/style combo box plus text boxes with step buttons and list choices, like Echo. Preview then Save applies exactly the shown settings.
- Crystallize Audio: style combo (Natural - smooth, mellow, classic; Thump - versatile EDM; Amped - exaggerated rock; Lyric - vocal forward; Deep - powerful bass), Bass / Mid / Treble in dB, style intensity, background noise removal % and whistle / sharp s-c reduction % (0 = off).
- Telephonic: sliders replaced by text boxes with lists.
- Settings: all home screen buttons settings moved into one "Home Screen Settings" button that opens its own screen. Home buttons are no longer read twice by the screen reader.
- Live recording: music always starts from the Start Marker (marker-mode combo removed). While paused, "Preview Recording So Far" (earlier part attached, music already mixed) and "Preview Last 10 Seconds" are available; Resume continues from the same point.

## Step 24 (v2.3.1, fixes)
- Chorus: the delay buffer was too small for the detuned voices (ArrayIndexOutOfBounds in the log) - fixed; Flanger/Chorus delays are also clamped.
- Live recording music: "Start marker mode" combo is back with the same two options and texts as Mix / Ducking (Cut Previous Music / Set Music Start Marker) and the same behavior.
- Live ducking without speech (Redmi Note 13): the leak estimate of the music in the microphone now rises slowly while not ducked and the subtraction margin is larger, so a microphone that hears its own speaker no longer ducks the music up and down.
- Microphone balance: noise suppressor removed (it pumped the voice level); the leak gate never closes completely (min 60 %) and holds longer, so a voice is not lost over loud music.
- Import / recover / delete / music import: the screen content is hidden (kept, not removed) and only the work (name, progress, Cancel) is shown until it is complete; this is in the shared screen frame, so Recent, Recorder, Convert and Merge all behave the same.
- Crystallize Audio styles are much gentler (smaller EQ, light compression, no distortion, no clipping, level never boosted beyond clipping).
- Error log: new WARNING entries and more ERROR entries for live recording (microphone init / read errors, echo canceller missing, dual-mic fallback, phone-sound loss, memory limit, suspected automatic ducking, microphone silence, leak gate holding the voice down, music player under-runs) plus a "live setup" line with all settings.

## Step 25 (v2.4)
- Sound Effects: the old generated sounds and categories are removed. The library is now the supplied pack (about 1750 real sounds in ~60 categories, assets/soundfx, stored uncompressed AAC; APK grows by about 34 MB). The licence list (sources_and_licenses.csv) is in assets/soundfx_info. "Unsorted_Check" was not included.
- Live ducking: with a headset the music leak subtraction is off (it made the music duck in quiet passages); the detection threshold has a higher floor (about -44 dB) and needs 100 ms of voice; on stereo phones the louder microphone is used for detection (two microphones could cancel each other).
- Live "Start marker mode": only the music from the Start Marker is played live; the earlier part is attached in front of the result (Preview, paused preview and saved audio) and is never ducked.
- Recent: after importing an audio the app returns to the player home screen. While an import / music import runs, Back and the recorder bar are hidden too.
- Error log: new RECORDER REPORT entry at every recording start (all active features) and full device details (brand, model, Android, security patch, processor, RAM, ROM, battery, audio); log trimming keeps whole entries.
- Crystallize Audio: Mid Bass added (Bass, Mid Bass, Mid, Treble). Chorus: 11 presets, richer voice modulation. Flanger: 8 stronger presets (feedback comb "jet" sweep), clearly different from Chorus.
- Volume lists use words (Low, Medium, High ...). Echo volume list too.
- Silence Remover (Effects): selected part or whole audio, RMS or Peak detection, level, shortest silence, silence left. Add Silence is in the Edit screen (not in the Effects menu).
- "Add to Save Selection", "Clear All Save Selection Parts", Save dialog "Save Selection".

## Step 26 (v2.5)
- Sound FX crash fixed (empty category list read at index 0): the screen shows "Loading the sound effects..." / "No sound effects were found" and never reads an empty list.
- "Add Silence" is now "Insert Silence" (Edit screen). "Remove Silence" is a Home button (Settings > Home Screen Settings can hide / move it) and no longer in Effects. New detection option "RMS + Peak together (deepest removal)".
- Choose Music import: the screen shows only "Importing music", the file name, the progress bar with percentage and Cancel (no title bar, headings or recorder bar).
- Recorder: "Set Quality for Recording" button with Format, Bitrate, Sample Rate and Channel combos; used for the recording and its saved file (microphone, phone sound, both, live). Music import / playback are not affected.
- Chorus: every voice is now a really detuned copy (two cross-faded moving delay taps) plus its own modulation, so 2 - 8 voices sound like several singers. Crystallize: no loudness matching any more (Bass / Mid Bass / Mid / Treble are heard as set; the level is lowered only if it would clip).
- Playback Speed: "Normal (1.00x)" is in the list.
- Live ducking (Redmi Note 13 "gale", MediaTek MT6769): detection now uses only the speech band 250 Hz - 3.8 kHz (rumble, hum and hiss bursts of that audio chain cannot duck the music).

## Step 27 (v2.5.1)
- Echo / Reverb feedback: without a headset the processed voice is never played on the speaker (only the music is monitored), so the microphone cannot record it again.
- Live ducking microphone stability: the phone's automatic gain control and noise suppressor are switched off (they pumped the level while music played); the leak gate dips at most 1 dB; the microphone is always captured at 44.1 / 48 kHz and the chosen Sample Rate is applied when saving (low capture rates degraded quality). Recorder saves now really use the "Set Quality for Recording" settings.
- Home screen: "Remove Silence" is button 9 by default (also placed there for existing layouts); still movable.

## Step 28 (v2.6)
- New Home button "Split Audios" (default position after "Remove Silence"; movable / hideable in Home Screen Settings). It splits the audio already imported in the app. Player with Rewind / Play / Fast Forward. "Split by Parts": 1, 2, 3, 5 or Custom parts (any number), equal length. "Split by Time": Start / End Marker with Hours, Minutes, Seconds, Milliseconds boxes, +/- buttons and "Set to Player Position"; "Save" stores one Start-End part, "Split" makes all saved parts. Results are part_1, part_2, ...: each can be played and saved (or Save All Parts) into a folder in the format set in Settings.
- Recorder, live music without a headset: the microphone now uses the unprocessed VOICE_RECOGNITION source (no phone echo canceller / noise reduction / auto gain), so the voice level stays stable like with a headset. New switch "Phone echo canceller (no headset)" (default off) brings back VOICE_COMMUNICATION if music from the speaker is heard too much. TalkBack speech outside live mode still uses echo cancelling. The recorder report shows phoneAec.
- Voice pitch: the app has no pitch / voice-changer processing in any recording mode; capture is at 44.1 / 48 kHz and the source is no longer the telephone-tuned one in live mode.

## Step 29 (v2.7)
- Split Audios follows Settings > Selection By: Marker (Start / End marker with playhead, +/- steps) or Typing (Start / End Time text windows). The other mode is hidden; changing it in Settings updates the screen at once. "All", "Save", "Split" as before.
- New effect "Pitch Control" (Effects menu): -12 ... +12 semitones in 0.5 steps, pitch only (resample + WSOLA time stretch back to the same length). Preview, then Save.
- "Stereo Converter" is now "3D Converter" everywhere. The effect "Mix" is now "Audio Video Mixer" (menu and screen title).
- Converter: the video switch is now "Switch Video to Audio" (lists videos, converts them to audio).
- Home button "Switch to Video Mode": Home becomes "Multi Video Editor" (Create Slideshow, Switch Video to Audio, Settings, Switch to Audio Mode). Create Slideshow: Choose Audio (system picker + Play Audio), Choose Images (one or many), time per image Automatic (audio length / number of images) or Set Seconds, Save -> MP4 (H.264 + AAC, 1280x720) made with MediaCodec / MediaMuxer. Fewer images than needed: they repeat; one image: it stays for the whole audio.

## Step 29.1 (v2.7.1)
- Build fix: the Video Mode function was renamed (switchVideoMode) because it clashed with the setter of the videoMode property (Platform declaration clash).

## Step 30 (v2.8) - Video Mode (Part 6 + 7)
- "Switch to Video Mode" / "Switch to Audio Mode" (Home button) swaps the whole workspace: the same Home screen, Selection, Edit, Effects (Pitch Control, 3D Converter, Audio Video Mixer, Echo ...), Split Audios, Convert and Settings now work on VIDEOS. Import lists videos only; the sound of the video is decoded and every audio tool edits it. In Video Mode the audio list is empty and untouched, and Recorder / Merge are hidden (audio only); "Create Slideshow" is a Home button there.
- Save in Video Mode makes an MP4: the picture of the original video is copied without re-encoding (whole video, or only the selected part = trimmed) and the edited sound is encoded as AAC under it. Split Audios / Save Selection parts are saved as part_N.mp4 videos. If an edit changed the length (cut, speed, silence), the picture cannot follow: a note says so.
- Separate history: Video Mode keeps its own private library (folder library_video) - Recent Files and the Recovered prompt show only videos in Video Mode and only audios in Audio Mode.
- Converter in Video Mode opens with "Switch Video to Audio" on (videos to any audio format).

## Step 31 (v2.9)
- Converter in Video Mode: unticked "Video to Audio" = video to video. Headings and buttons say video. Choose Video Format (MP4 H.264, MP4 H.265, 3GP H.264 - only those the phone can encode), Choose Resolution (short side: original, 144p ... 1440p, never enlarged), Choose Frame Rate (original, 10 ... 60 fps), Choose Video Bitrate (automatic or 250 kbps ... 16 Mbps). Done with MediaCodec (decode, scale in software, encode); the sound is copied (AAC) or converted to AAC. Ticked = videos to audio files as before. Output: overwrite / default folder / Movies/Multi Video Editor.
- Video Mode names: Audio Ducking -> Video Ducking, Split Audios -> Split Videos (title, button, texts), Add Loop in Video. Sound Effects, Recorder and Merge are hidden in Video Mode (audio only).
- Open with / Share: the VIEW, SEND and SEND_MULTIPLE filters are removed from the manifest; the app is not listed there any more.
- App name by mode: two launcher aliases (AudioLauncher "Multi Audio Editor", VideoLauncher "Multi Video Editor"); the switch enables one and disables the other (DONT_KILL_APP). Some launchers need a moment or a restart of the launcher to show the new name.
- Sound effects: 1754 -> 915. Every category lost 50 (categories with 56+ effects) or 10 (the others; small categories keep at least 4). Removed first: dual-mono (not real stereo) files, weak quality (clipping, very quiet, noisy, too short), the same effect twice; then the lowest quality score. Nothing new was added. List: assets/soundfx_info/removed_effects.txt. Assets: 34 MB -> 19 MB.
