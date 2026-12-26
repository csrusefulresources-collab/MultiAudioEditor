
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
