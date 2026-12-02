# StemSolo — On-Device AI Stem Separator, Mixer & Sing-Along Studio (Android)

**StemSolo** is a 100% offline, on-device Android (Kotlin + Jetpack Compose + Material 3) audio stem separator, multi-stem studio mixer, musician practice tool, and sing-along vocal recording studio. Import any local song (**MP3, WAV, M4A, FLAC, OGG**) and isolate **Drums, Bass, Other, Instruments, and Vocals** locally with zero servers, zero subscriptions, and zero FFmpeg bloat.

---

## Key Features

### 1. 4-Stem & 2-Stem On-Device AI Separation
- **Bundled Pure-TFLite Neural Models (`TFLITE_BUILTINS` — zero Flex delegate bloat):**
  - `app/src/main/assets/spleeter_4stems_fp16.tflite` — Separates **Drums, Bass, Other, and Vocals** (ELU U-Net).
  - `app/src/main/assets/spleeter_2stems_fp16.tflite` — Fast **Instruments + Vocals** isolation (LeakyReLU/ReLU U-Net).
  - **In-App Multi-Model Selector** — Switch between bundled 4-stem, 2-stem, custom imported `.tflite` models, or the built-in zero-download **Spectral DSP** engine.
- **Zero-OOM Streaming Pipeline (~28 MB Constant Heap):**
  - Native `MediaExtractor` + `MediaCodec` decoding ([AudioDecoder.kt](app/src/main/java/com/stemsolo/app/audio/AudioDecoder.kt)) straight to disk-backed 16-bit stereo PCM.
  - Multi-core **XNNPACK FP32 SIMD** inference ([TFLiteStemSeparatorEngine.kt](app/src/main/java/com/stemsolo/app/ml/TFLiteStemSeparatorEngine.kt)) preserving full 32-bit activation fidelity, paired with precomputed Float32 packed stereo FFT ([Fft.kt](app/src/main/java/com/stemsolo/app/ml/Fft.kt)), off-heap Direct `ByteBuffer` I/O, Wiener soft masking, exact time-domain vocal residual, and 64 KB sliding overlap-add rings.

### 2. Focused Studio UX, Multi-Stem Mixer, Master EQ & Queue Playback
- **Clean 2-Tab Navigation (`Studio` | `Library`):** Dedicated Studio workspace with a pinned compact **Waveform + Transport** deck, 3 focused sub-tabs (**Mixer** | **Practice** | **Sing**), and a Spotify-style docked **Mini-Player Bar** when browsing your Library.
- **Lockstep `AudioTrack` Streaming ([StemAudioPlayer.kt](app/src/main/java/com/stemsolo/app/audio/StemAudioPlayer.kt)):** Single-thread serialized audio engine with a unified compact mixer console, live 18-segment LED VU meters, **Mute / Solo**, instant mode presets (**Instruments / Original / Drums / Bass / Vocals**), and glitch-free 60fps waveform scrubbing.
- **3-Band Master EQ & Speaker Presets ([MasterEqProcessor.kt](app/src/main/java/com/stemsolo/app/audio/MasterEqProcessor.kt)):** Real-time **Bass (120 Hz) / Mid (1 kHz) / Treble (7.5 kHz)** tone shaping (`−9 dB` to `+9 dB`) with 5 presets (`Flat`, `Bass Boost`, `Bright Pop`, `Warm Acoustic`, `Club V`) applied identically in live playback and exported M4A/WAV mixes.
- **Repeat, Shuffle & Track Queue ([PlaybackQueue.kt](app/src/main/java/com/stemsolo/app/audio/PlaybackQueue.kt)):** **Loop All Songs**, zero-gap **Repeat 1**, **Repeat Off**, **Shuffle** with preserved previous-track order, and **Previous / Next** track skipping (preserving your active listening mode across songs).
- **Custom Adaptive & Material You Monochrome App Icon** (`res/drawable/ic_launcher_*.xml`).

### 3. Background Playback & Android 13–16 Media Controls
- **Foreground Media & Separation Service ([StemSoloService.kt](app/src/main/java/com/stemsolo/app/service/StemSoloService.kt)):** Keeps both long AI separations (`PARTIAL_WAKE_LOCK`) and live stem mixing running seamlessly with screen off or app minimized.
- **Notification Shade & Lockscreen Controls:** Tap-to-reopen app (`setSessionActivity`), Play/Pause, **Previous / Next song** (including Bluetooth headsets), `-10s` / `+10s` seek controls, background auto-advance/looping, live seekbar synced to playback speed, Audio Focus handling, and auto-pause on headphone unplug (`ACTION_AUDIO_BECOMING_NOISY`).

### 4. Musician Practice Tools & Metronome
- **Sample-Exact A–B Loop Repeat:** Visual loop highlight on the waveform scrubber with lockstep wrap-around across all active stems.
- **Pitch-Locked Tempo (`0.5×–1.5×`) & Key Transpose (`-6` to `+6` semitones):** Powered by Android `PlaybackParams` and equal-temperament pitch math ([PracticeMath.kt](app/src/main/java/com/stemsolo/app/audio/PracticeMath.kt)).
- **Practice Metronome & Tap-Tempo BPM ([MetronomeEngine.kt](app/src/main/java/com/stemsolo/app/audio/MetronomeEngine.kt)):** Warm studio woodblock click track (`40–220 BPM`, accented Beat 1) with Tap-Tempo and Click Volume control (monitored live only, never baked into exports).

### 5. Karaoke Mode, Multi-Take Sing-Along & Pro Studio Vocal FX
- **Auto-Scrolling Synced Lyrics ([LrcParser.kt](app/src/main/java/com/stemsolo/app/lyrics/LrcParser.kt), [LrcLibClient.kt](app/src/main/java/com/stemsolo/app/lyrics/LrcLibClient.kt), [KaraokeUi.kt](app/src/main/java/com/stemsolo/app/ui/KaraokeUi.kt)):**
  - **1-Tap Online Synced Lyrics Search** via free `lrclib.net` with smart filename cleanup and duration-matched ranking — cached permanently in `lyrics.lrc` for 100% offline reuse.
  - **Offline `.LRC` Import, Paste & Tap-to-Sync Studio:** Stamp timestamps in real time on plain lyrics, nudge timing (`±0.25s`), and tap any lyric line to seek.
  - **Full-Screen Karaoke Stage:** Distraction-free dark stage with screen keep-awake, 3-dot intro/interlude entrance countdown, floating **Guide Vocals (0%–50%)** slider, quick Key Transpose (`-1 / +1 st`), Next Song, and live **REC** with 4-beat visual count-in.
- **Multi-Take Overdub Recording & 4-Beat Studio Count-In ([VocalRecorder.kt](app/src/main/java/com/stemsolo/app/audio/VocalRecorder.kt), [RecordingAlignment.kt](app/src/main/java/com/stemsolo/app/audio/RecordingAlignment.kt)):** Optional **4-3-2-1 audio/visual count-in**, punch-in recording over your custom stem mix, **up to 5 takes per song (`Take 1`–`Take 5`)** with instant live A/B switching, live mic LED VU meter, waveform take ribbon, and real-time **Timing Sync (`-250 ms` to `+250 ms`)** latency alignment.
- **8-Stage Studio Vocal FX Chain ([VocalFxProcessor.kt](app/src/main/java/com/stemsolo/app/audio/VocalFxProcessor.kt)):** Transforms dry phone-mic recordings into mix-ready vocals identically in live playback and exported covers:
  1. 95 Hz rumble/pop High-Pass Filter
  2. 4-Band Studio Vocal EQ (warmth, 285 Hz mud cut, 3.5 kHz presence, 9.5 kHz silky air)
  3. **6.8 kHz Split-Band De-Esser** (dynamically tames harsh "S/T/SH" phone-mic sibilance)
  4. Soft-Knee Noise Gate for clean pauses
  5. Optical-Style Vocal Compressor + auto makeup gain
  6. **Stereo LFO-Modulated Vocal Doubler** (band-limited pop/R&B stereo width)
  7. True-Stereo Pre-Delayed Plate/Hall Reverb with 240 Hz return HPF and 2-second tail
  8. **Sidechain Mix Glue + Analog Soft-Limiter** (gently carves a ~1.7 dB pocket in the beat while singing)
- **5 Instant Presets:** `Studio Pop`, `Warm R&B`, `Arena Hall`, `Tight Booth`, and `Dry / Off` (live A/B compare) + live **Reverb Space**, **Studio Clarity**, **Vocal Compression**, **De-Esser**, and **Vocal Doubler** sliders.

### 6. Compressed `.m4a` Saved Library, Cover Persistence & Export/Share
- **Saved Library ([TrackLibraryRepository.kt](app/src/main/java/com/stemsolo/app/audio/TrackLibraryRepository.kt), [AacM4aCodec.kt](app/src/main/java/com/stemsolo/app/audio/AacM4aCodec.kt)):** Compresses stems and recorded vocal covers to AAC `.m4a` (~10× smaller than raw PCM), persists Vocal FX & sync settings per song, displays **`4-STEM` / `2-STEM` / `COVER`** badges, and supports **Search, Filter (`All` / `4-Stem` / `Covers`), and Track Rename**.
- **Export & Share ([AudioExporter.kt](app/src/main/java/com/stemsolo/app/audio/AudioExporter.kt), [WavFileWriter.kt](app/src/main/java/com/stemsolo/app/audio/WavFileWriter.kt)):** Renders custom stem mixes or full vocal covers to **Compact M4A (192 kbps AAC)** or **Lossless 16-bit WAV** via Android Storage Access Framework or native Share Sheet (`FileProvider`).

---

## Regenerating the `.tflite` Models in Google Colab

Both models are exported directly from Deezer's official Spleeter checkpoints using standard TensorFlow 2.x / Keras 3 (no legacy `pip install spleeter` required):

- **4-Stem Model (`spleeter_4stems_fp16.tflite`):** Upload [ml/StemSolo_Spleeter_4Stems_TFLite.ipynb](ml/StemSolo_Spleeter_4Stems_TFLite.ipynb) to Google Colab and run all cells.
- **2-Stem Model (`spleeter_2stems_fp16.tflite`):** Upload [ml/StemSolo_Spleeter_2Stems_TFLite.ipynb](ml/StemSolo_Spleeter_2Stems_TFLite.ipynb) to Google Colab and run all cells.

Drop the exported `.tflite` files into `app/src/main/assets/` or import them at runtime via the in-app **Engine Settings** sheet.

---

## Building & Testing (`v1.0.0`)

```bash
# Run all 40 JVM unit tests (FFT, DSP, WAV/M4A exporter, library, practice math, vocal FX, EQ, metronome, lyrics)
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build optimized R8 release APK (uses debug key by default; set STEMSOLO_KEYSTORE_* env vars for Play Store signing)
./gradlew assembleRelease
```
