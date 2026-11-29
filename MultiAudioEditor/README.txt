Multi Audio Editor - Step 2 (v0.2)
Kotlin + Jetpack Compose (Material 3), minSdk 24, compileSdk 34
AGP 8.5.2, Kotlin 2.0.20, Gradle 8.9, JDK 17.

Step 1: Home, Settings (Typing/Marker), multi import (max 4), list, tap-to-select.
Step 2: Selection screen (Marker + Typing), playback (Play/Pause, +-10s), Edit panel
        (Trim, Delete, Copy, Cut, Paste, Echo presets + Custom, stereo), Save (WAV).
Step 3 (v0.3): Selection "Save" returns to Home; import progress bar with %;
        empty-list heading removed; Home "Save" button (appears after editing) exports WAV.
Step 4 (v0.4): Effects menu (Echo, Reverb presets, Mix), Play 1/2/3/Stop, effects + mix only on the
        selected part (preview + apply), volume sliders -40..100, music loop/start point. Save = whole audio.
