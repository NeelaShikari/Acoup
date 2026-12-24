# Acoup

Acoup sends small images between Android phones using audible sound. The receiver draws each strip as it arrives. No internet connection is needed for transfers.

**[Download Acoup · All releases](https://github.com/NeelaShikari/Acoup/releases)** · Android 8.0+ · Kotlin · [Version history](CHANGELOG.md)

**Experimental.** Reception depends on the speaker, microphone, placement and background noise. Reliable range is still under investigation. Avoid sending sensitive images because anyone nearby can record the sound.

## Sound calibration

Use the same version on both phones. Select the microphone under Receive → Settings, then open **Dev Tools** on both phones. Tap **Start receiver** on the listening phone. When it says Listening, play one test on the sender. Keep both phones still, use the built-in speaker at low volume and disconnect headphones.

- **Play high band test** takes about 74 seconds. A short audible start signal lets the receiver report even completely missing high bands. The sweep measures 10–22 kHz. The 2–5 kHz reference and four higher bands (14–17, 16–19, 17–20 and 18–21 kHz) each carry five 96-byte packets at 1.5 ms and five at 2 ms. Each band carries its own timing chirps. The entire test plays at one third the digital amplitude of the other tests. Keep volume low even when you cannot hear the tones. Stop if uncomfortable.
- **Play speed test** takes about 60 seconds. It compares 4-FSK at 2–5 kHz with 8-FSK at 1–8 kHz. Each uses 1.25, 1.5, 1.75 and 2 ms per symbol with 24-byte and 96-byte payloads. The bands differ, so results reflect frequency response as well as tone count.
- **Play quick test** keeps the 26-second v0.8 comparison of 4-FSK and differential QPSK with 24-byte payloads.

Quick and Speed start with eight equal-amplitude tones from 1 to 8 kHz. Level shows the received tone in dBFS. Rise compares tone power with the same frequency during the quiet interval.

The 18–21 kHz labels show what Android reports for the local device’s default microphone and speaker. Use the measured results to judge the actual connection. The high band summary lists the highest band with five exact packets at one timing. Repeat in the opposite direction to evaluate a possible return channel.

Every setting sends five known packets with the same convolutional error correction. **OK** counts exact matches. **Miss** counts missing timing signals. Other failures had data errors. **B/s** divides the bytes in exact matches by the time for all five attempts, including chirps, gaps and coding overhead. It excludes the initial tone sweep. Speed highlights the fastest setting with five exact matches.

Use **Copy results** and repeat with the same spacing, orientation and volume. Five packets cannot establish long-term reliability. These measurements use their own packet format and do not predict exact image transfer times or change image settings. Audio stays in memory.

## Comparing playback paths

For a controlled comparison, use Test tools → Send test bars in the emulator and compare with playing the original 0.7 test WAV on the PC. The fixture contains the same PCM. Following digital playback the sender reports Android AudioTrack underruns. A zero count cannot rule out Windows or emulator processing.

Save WAV for PC comparison stores the selected digital transmission in app storage, replacing the previous signal.wav. Copy-Acoup-WAV.cmd retrieves it from the running Acoup emulator to the launcher folder. It contains your encoded image. Use v0.17 on both devices for the new 4-FSK mode.

Install the same APK on both Android 8.0+ phones. Begin in a quiet room at close range with moderate volume. Keep both apps visible. Sound carries the image without encryption. Nothing is uploaded.

## Mode selection

Open **Send → Settings → Mode** to choose Digital · Quality, Digital · Fast or Analog. Quality uses the 4-FSK format. Digital Robust and Analog Classic remain in the source for legacy support and are hidden from the picker. Start a fresh listening session for each transmission.

**Digital · Quality** is the default. **Symbol duration** defaults to Auto, with 1.5 ms as the initial fallback. You can also choose 1.25, 1.5, 1.75 or 2 ms manually. The last manual duration becomes the fallback when you return to Auto. Longer symbols increase playback time. The preview shows a range from confirmed delivery to full backup playback. Both include the warm-up and repair blocks. Detailed photos can exceed a minute.

### Adaptive compression

Digital modes default to **Settings → Compression → Adaptive**. The sender compares several JPEG quality levels against the original quality-85 encoding. It selects a smaller result only when the decoded RGB error stays within the quality limits, packed data shrinks by at least 5%, and the 4-FSK block count falls. The preview shows the chosen JPEG quality and byte savings.

Select **Compression → Original** to keep quality 85. All choices use the existing JPEG transfer format and work with older receivers. Analog mode is unchanged. The error comparison is a rough quality measure, and savings vary by image.

The new mode uses the 2–5 kHz signal from the speed test. Each 96-byte packet carries 84 data bytes, eight bytes of strip information and a four-byte checksum. The receiver tries the four durations until a checksum passes, then keeps that timing for this session. One extra block per strip or header can repair one missing block. The receiver displays the detected duration and counts of valid and failed blocks. Missing chirps are excluded from these counts.

### Automatic speed selection

Select **Send → Settings → Mode → Digital · Quality** and use **Symbol duration → Auto**. The last manual duration (initially 1.5 ms) is the fallback. The receiver only needs **Start listening**. Use low speaker volume on both phones and allow microphone access. Auto keeps the selected frequency band throughout the transfer and chooses the symbol duration independently of the fallback.

Before a photo, Auto spends about 3–4 seconds measuring the four tones and sending a short known packet at each speed. The receiver recommends the fastest timing with an exact payload and a clear enough signal. It suggests 2 ms if none passes. The short test cannot guarantee full image delivery. The receiver also uses bounded tone weights to retry failed checksums, accepting only a valid result.

**Auto** on the progress screen shows the speed returned for this transfer. **Fallback** means the sender missed the recommendation and used the previous manual speed. The sender reports whether it detected a reply marker or had a microphone problem. The receiver shows whether a probe passed and whether reply playback finished. A suggestion alone does not confirm the sender received it. Without sender microphone access the app skips the check and sends one way. The receiver detects the actual speed independently. A missing final confirmation still causes a backup header. WAV exports, silent tests and Test reply use the manual setting.

### Quiet mode

Select **Send → Settings → Mode → Digital · Quality**, then **Frequency → Quiet**. Standard uses 2–5 kHz by default. Quiet uses 18–21 kHz for the warm-up, synchronization, image blocks, repair blocks, backup and confirmation exchange. The receiver detects both band and symbol duration. Auto is the default timing setting. The estimated time and image quality are the same for either band.

Use low speaker volume on both phones and keep them away from ears. Quiet can still be audible. The app uses the high band calibration level and leaves device volume unchanged. If confirmation fails, the backup stays in the selected band. Test in both directions because the return path can differ.

### Two-way confirmation

Install v0.17 on both phones and use the built-in speakers at low media volume. Allow microphone access on the sender for the reply. If permission is denied the sender plays the full one-way transmission. Start listening on the receiver before sending.

After the last strip and its repair block, the sender asks for confirmation and listens for two seconds. Only a receiver with all strips decoded and a matching image identifier answers. It sends two short copies of the same reply, each carrying a reply code and the image CRC. The receiver reports **Reply played** once playback finishes. It then stops listening. Only the sender can tell whether the reply arrived. The sender shows **Image confirmed · Backup skipped** if it hears the matching reply. This checks delivery without authenticating a particular device.

If the reply is missing or damaged, the sender plays the backup header. A missed reply can happen even with a complete image. The backup can restore a lost header but cannot replace a missing strip. There are no per-packet replies. WAV exports and silent tests keep the full one-way signal.

### Test the return path

Open **Receive → Start listening** on one phone. On the sender use **Digital · Quality** and select **Send → Test tools → Test reply**. This takes a few seconds and uses the selected frequency and timing without transmitting a photo. Repeat in Standard and Quiet with the phones in the same positions.

- **Reply received** means the sender decoded a matching reply.
- **No reply tone detected** means the sender found no recognizable reply marker. Check the receiving phone’s media output and try reversing the phones.
- **Reply signal detected but mismatched or damaged** means a marker arrived without a valid matching payload.
- **Microphone unavailable** or **Microphone returned silence** points to the sender’s recording path. Check microphone access and competing audio apps.

### Other modes

**Digital Robust** retains the previous format. Each 128-byte block uses four tones, interleaving, convolutional coding and a CRC. One extra XOR block can repair one missing block per group. Robust begins with a 1.2-second warm-up. Wait for Ready before starting playback. The four dB readings show the strongest 60 ms increases at 1, 2, 3 and 4 kHz relative to the initial 400 ms of background audio. They include any other sounds at those frequencies. Reading indicates a pending block. Valid and Failed count completed CRC checks only. A missed sync increments neither counter. The receiver can finish before the redundant header. If strips are missing, record the Valid and Failed counts before stopping.

## Try Digital
1. On the receiver select Receive, Standard mic, Start listening.
2. On the sender choose a photo. Open Settings → Image size to change Standard (up to 128 pixels) or Detail (up to 192). The estimate includes a backup header and pauses. Open Test tools → Test digital audio silently for an optional local JPEG and PCM round trip.
3. Tap Send with sound. The receiver recognizes the format and displays strips as they arrive. Use Save PNG when complete. If playback ends with the receiver still waiting, tap Stop to save a partial image.
4. If Digital stays at zero, move closer or try Analog. Digital counts recognized packet headers and Valid counts accepted packets. Start a fresh listening session before changing formats.

Digital modes use 16-row JPEG strips with adaptive quality or the original quality 85. Fast uses 48 kHz differential QPSK. A convolutional code corrects some bit errors. CRC-32 rejects corrupted packets. A second copy of the shared JPEG bytes at the end lets the decoder recover if it missed the first header. Missing strips remain blank. There is no automatic retransmission. Android JPEG output varies by device. The earlier desktop lab uses a different packet format.

## Analog scans
Choose **Send → Settings → Mode → Analog**. Start with **Balanced**. The receiver automatically detects the speed and frequency. Choose Standard or Quiet under Frequency. Use low volume and keep the speakers away from ears. Analog scans are one-way.

| Scan speed | Time per sample | 128 × 80 playback |
| --- | --- | --- |
| Fast | 1 ms | 31 s |
| Balanced | 1.25 ms | 36 s |
| Fine | 1.5 ms | 41 s |
| Analog Classic | 1.75 ms | 51 s |

Times include playback padding, rounded up. The saving varies with image dimensions. A short 4-FSK header protects each row address and image dimensions. Brightness and color still travel as continuously varying tones. The decoder checks the timing chirp for a distinct echo before applying correction. Room reflections and phone hardware can affect quality.

Analog defaults to five interleaved passes. The first sends roughly every fifth row across the image. The receiver estimates the gaps, and each later pass replaces more estimates with received rows. Each row is sent once, so the full transfer has the same audio length as two-pass mode at the same speed and size. Only received rows count toward completion.

Under **Send → Settings → Refresh passes**, choose **2 passes** to send to older receivers. Five-pass transfers require v0.24 or newer on the receiving phone. If the final scheduled row is missing, tap Stop to keep the partial image.

The hidden legacy **Analog · Classic** implementation sends the original audible waveform for older receivers. It uses a fixed speed and frequency.

## Build

The supplied APK was built using build.ps1 in the original workspace with the adjacent work directory. For a separate checkout use Gradle 8.10.2, Java 17 and Android SDK 35 with gradle assembleDebug at the project root. GitHub Actions builds a debug APK with Gradle. Use the release APK for updates to existing installations. The debug signing key stays outside the source archive.


## PC tests
From the source folder with Kotlin and Java 17 installed, run the following commands.

    kotlinc src/Adaptive.kt src/Analog.kt src/Scan.kt src/InputMonitor.kt src/Digital.kt src/CompressionPolicy.kt src/Modem.kt src/Tones.kt src/Trellis.kt src/Robust.kt src/Fsk.kt src/Receipt.kt src/Wave.kt src/Calibration.kt src/EightFsk.kt test -include-runtime -d checks.jar
    java -cp checks.jar acoup.ReceiptTestKt
    java -cp checks.jar acoup.CalibrationTestKt
    java -cp checks.jar acoup.ScanTestKt
    java -cp checks.jar acoup.InputMonitorTestKt
    java -cp checks.jar acoup.AdaptiveTestKt
    java -cp checks.jar acoup.CompressionTestKt
    java -cp checks.jar acoup.AnalogTestKt
    java -cp checks.jar acoup.PassTestKt
    java -cp checks.jar acoup.DigitalTestKt sample.png fast.wav robust.wav
    java -cp checks.jar acoup.BurstTestKt
    java -cp checks.jar acoup.RangeTestKt
    java -cp checks.jar acoup.WaveTestKt assets/bars.wav

DigitalTest uses desktop JPEG encoding and verifies the same modem and packet assembly used on Android. It generates four-strip color test WAVs. The sample image is processed locally and is not in that WAV. Actual Android JPEG handling, audio routing and acoustic range require device testing.

## Roadmap

- Validate Quiet mode and its return channel on more phone pairs.
- Compare analog speeds and echo correction on physical phones.
- Evaluate automatic speed selection on more phone pairs.
- Add optional two-way cleanup for missing digital strips and assess noisy analog rows separately.
- Validate adaptive compression on more phones and images, then refine the interface, performance and battery use.
