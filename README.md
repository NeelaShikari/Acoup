# Acoup

Acoup sends small images between Android phones using audible sound. The receiver draws each strip as it arrives. No internet connection is needed for transfers.

**[Download Acoup v0.8 APK](https://github.com/NeelaShikari/Acoup/releases/download/v0.8/Acoup-0.8.apk)** · Android 8.0+ · Kotlin · [Version history](CHANGELOG.md)

**Experimental.** Reception depends on the speaker, microphone, placement and background noise. Reliable range is still under investigation. Avoid sending sensitive images because anyone nearby can record the sound.

## Calibrate two phones

Use v0.8 on both devices. Keep their spacing, orientation and speaker volume fixed throughout the run. Select a mic mode under Receive if needed. Open **Calibrate** on both phones. Tap **Start receiver** on the listening phone. Once it says Listening, tap **Play test on this phone** on the sending phone. The test uses moderate speaker volume set by the user. Keep earphones out of your ears.

The 26-second test plays eight tones at equal digital amplitude from 1 through 8 kHz. Level is the measured tone amplitude in dBFS. Rise compares tone power against the same frequency during the quiet interval. The readings include effects of both devices and the room.

Each row compares five known 24-byte packets using the same convolutional code. The four-tone tests use 1–4, 2–5 and 5–8 kHz, with 1 or 2 ms per symbol. Differential QPSK tests use carriers at 2, 4 and 6 kHz, with 0.5, 1 or 2 ms per symbol. Each packet has a timing chirp. OK means every decoded byte matched. Miss means the timing chirp was lost. A detected packet with incorrect bytes counts toward neither column.

Use **Copy results** to share the measurements. Audio stays in memory. Repeat in both directions before interpreting differences. These probes are shorter than image packets and use their own framing. They do not change image transmission settings or guarantee a transfer rate.

## Comparing playback paths

For a controlled comparison, use Send test bars in the emulator and compare with playing the original 0.7 test WAV on the PC. The fixture contains the same PCM. Following digital playback the sender reports Android AudioTrack underruns. A zero count cannot rule out Windows or emulator processing.

Save WAV for PC comparison stores the selected digital transmission in app storage, replacing the previous signal.wav. Copy-Acoup-WAV.cmd retrieves it from the running Acoup emulator to the launcher folder. It contains your encoded image. The Android receiver needs no update from 0.7.

Install the same APK on both Android 8.0+ phones. Begin in a quiet room at close range with moderate volume. Keep both apps visible. Sound carries the image without encryption. Nothing is uploaded.

## Mode selection

Tap the mode button on Send to cycle Digital Robust, Digital Fast and Analog. Use 0.7 at both ends for the new warm-up and filtering. Fast retains the 0.5 signal. Start a fresh listening session before changing modes.

Robust is the default. Each 128-byte block uses four tones, interleaving, convolutional coding and a CRC. One extra XOR block can repair one missing block per group. Robust begins with a 1.2-second warm-up. Wait for Ready before starting playback. The four dB readings show the strongest 60 ms increases at 1, 2, 3 and 4 kHz relative to the initial 400 ms of background audio. They include any other sounds at those frequencies. Reading indicates a pending block. Valid and Failed count completed CRC checks only. A missed sync increments neither counter. The receiver can finish before the redundant header. If strips are missing, record the Valid and Failed counts before stopping.

## Try Digital
1. On the receiver select Receive, Standard mic, Start listening.
2. On the sender choose a photo. Tap the size control to change Standard (up to 128 pixels) or Detail (up to 192). The estimate includes a backup header and pauses. Tap Test digital audio silently for an optional local JPEG and PCM round trip.
3. Tap Send with sound. The receiver recognizes the format and displays strips as they arrive. Use Save PNG when complete. If playback ends with the receiver still waiting, tap Stop to save a partial image.
4. If Digital stays at zero, move closer or try Analog. Digital counts recognized packet headers and Valid counts accepted packets. Start a fresh listening session before changing formats.

Both digital modes use JPEG quality 85 and 16-row strips. Fast uses 48 kHz differential QPSK. A convolutional code corrects some bit errors. CRC-32 rejects corrupted packets. A second copy of the shared JPEG bytes at the end lets the decoder recover if it missed the first header. Missing strips remain blank. There is no automatic retransmission. Android JPEG output varies by device. The earlier desktop lab uses a different packet format.

## Analog fallback
Tap Digital on the sender to switch to the v0.4 two-pass format. The first pass duplicates even rows. The second replaces them with odd rows. A received row can still contain color noise. The v0.5 receiver also understands v0.3 analog scans.

## Build

The supplied APK was built using build.ps1 in the original workspace with the adjacent work directory. For a separate checkout use Gradle 8.10.2, Java 17 and Android SDK 35 with gradle assembleDebug at the project root. GitHub Actions builds a debug APK with Gradle. Use the release APK for updates to existing installations. The debug signing key stays outside the source archive.


## PC tests
From the source folder with Kotlin and Java 17 installed, run the following commands.

    kotlinc src/Scan.kt src/InputMonitor.kt src/Digital.kt src/Modem.kt src/Tones.kt src/Trellis.kt src/Robust.kt src/Wave.kt src/Calibration.kt test -include-runtime -d checks.jar
    java -cp checks.jar acoup.CalibrationTestKt
    java -cp checks.jar acoup.ScanTestKt
    java -cp checks.jar acoup.DigitalTestKt sample.png fast.wav robust.wav
    java -cp checks.jar acoup.BurstTestKt
    java -cp checks.jar acoup.RangeTestKt
    java -cp checks.jar acoup.WaveTestKt assets/bars.wav

DigitalTest uses desktop JPEG encoding and verifies the same modem and packet assembly used on Android. It generates four-strip color test WAVs. The sample image is processed locally and is not in that WAV. Actual Android JPEG handling, audio routing and acoustic range require device testing.
