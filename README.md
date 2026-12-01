# StemSolo — On-Device Instrumental Isolation App (Android)

StemSolo lets you pick any local audio file (**MP3, WAV, M4A, FLAC, OGG**) and listen to **instruments only**, **vocals only**, or a real-time custom blend — 100% offline on-device with zero server costs.

## Features & Architecture

- **Zero-Bloat Native Decoding ([AudioDecoder.kt](app/src/main/java/com/stemsolo/app/audio/AudioDecoder.kt)):** Streams local audio files through Android's built-in `MediaExtractor` + `MediaCodec` directly into disk-backed 16-bit stereo PCM (< 1 MB heap, no FFmpeg bloat, no dangerous storage permissions via Android SAF).
- **On-Device Neural Separation ([TFLiteStemSeparatorEngine.kt](app/src/main/java/com/stemsolo/app/ml/TFLiteStemSeparatorEngine.kt)):**
  - Bundled with a pure `TFLITE_BUILTINS` FP16 Spleeter 2-stems model (`app/src/main/assets/spleeter_2stems_fp16.tflite`) — **no 30 MB+ `SELECT_TF_OPS` Flex delegate required**.
  - Multi-threaded **XNNPACK FP32 SIMD** (preserves full 32-bit activation fidelity across Spleeter's wide dynamic range without FP16 GPU precision loss).
  - Parallel multi-core **precomputed Float32 packed stereo FFT** ([Fft.kt](app/src/main/java/com/stemsolo/app/ml/Fft.kt)), bulk off-heap Direct `ByteBuffer` tensor I/O, exact time-domain residual vocal synthesis, and a 64 KB sliding overlap-add ring (~28 MB constant RAM regardless of song length).
  - Supports importing custom `.tflite` models at runtime via the in-app Engine Settings sheet.
- **Persistent Saved Library ([TrackLibraryRepository.kt](app/src/main/java/com/stemsolo/app/audio/TrackLibraryRepository.kt)):** Automatically saves separated stems locally so previously processed songs reload instantaneously.
- **Built-In Spectral DSP Engine ([SpectralVocalCancellerEngine.kt](app/src/main/java/com/stemsolo/app/ml/SpectralVocalCancellerEngine.kt)):** Fast STFT Mid/Side vocal suppressor that preserves sub-bass/kick and stereo instruments.
- **Real-Time Dual-Stem Mixer & WAV Export ([StemAudioPlayer.kt](app/src/main/java/com/stemsolo/app/audio/StemAudioPlayer.kt), [WavFileWriter.kt](app/src/main/java/com/stemsolo/app/audio/WavFileWriter.kt)):** Sample-accurate live mixing via `AudioTrack`, interactive waveform scrubber, instant presets (**Instruments / Original / Vocals Only**), and 16-bit stereo `.wav` export.

## Regenerating the `.tflite` Model in Google Colab

Upload [ml/StemSolo_Spleeter_2Stems_TFLite.ipynb](ml/StemSolo_Spleeter_2Stems_TFLite.ipynb) to Google Colab and run all cells to export `spleeter_2stems_fp16.tflite` from Deezer's official `2stems` weights using standard TensorFlow 2.x (no legacy `pip install spleeter` required).
