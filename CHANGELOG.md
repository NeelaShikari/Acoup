# Version history

Versions through v0.7.1 were recovered from release archives. Their Git dates reflect the import.

| Tag | Changes |
| --- | --- |
| v0.27 | Removes the extra touch highlight from buttons while keeping the ripple and press animation. |
| v0.26 | Quicker button feedback and panel transitions. Live tone analysis runs only while Signal details is open. Reuses prepared transfers when settings are unchanged. |
| v0.25 | Renames Calibrate to Dev Tools. Adds subtle button press feedback and animated settings panels, respecting Android’s animation setting. |
| v0.24 | Analog defaults to five interleaved passes with interpolated previews. Two-pass transmission remains available for older receivers. |
| v0.23 | Simplifies the mode picker to Digital · Quality, Digital · Fast and Analog. Auto is the default symbol duration with a 1.5 ms initial fallback. Legacy modes remain in the code. |
| v0.22 | Restores the mint color for the Stop button. |
| v0.21 | Groups transfer and image settings, adds clear empty states, and moves live microphone diagnostics behind Signal details while listening. |
| v0.20 | Adaptive JPEG quality for smaller digital transfers, with the original quality-85 option. |
| v0.19 | Displays the installed app version in the main screen and calibration reports. |
| v0.18 | Repeats speed replies four times, reserves time for the receiver to finish replying, and shows probe and reply diagnostics. |
| v0.17 | Optional Auto symbol duration for Digital 4-FSK. Measures four speeds and tone levels before sending, uses a matching reply, and keeps the last manual speed as fallback. |
| v0.16 | New Analog mode with Fast, Balanced and Fine scan speeds, optional Quiet transmission, echo correction and interpolated first-pass previews. Analog Classic preserves the previous signal. |
| v0.15 | Added a short two-phone reply test, repeated confirmations, a longer listening window and clearer results for missed replies. |
| v0.14 | Optional Quiet mode for 4-FSK uses 18–21 kHz for image data and confirmations. The receiver detects the band automatically. Standard stays the default. |
| v0.13 | Added high band calibration with 10–22 kHz tone levels and 50 packets across five bands. Image transmission is unchanged. |
| v0.12 | Simplified Send and Receive, added direct choices under Settings, and grouped diagnostics under Test tools. Audio and image formats remain unchanged. |
| v0.11 | Added a short sound confirming complete 4-FSK images. The sender skips the backup header only on a matching reply. Image compression and strip repair are unchanged. |
| v0.10 | New default 2–5 kHz 4-FSK image mode with adjustable symbol duration, automatic timing detection, strip repair and playback estimates. Legacy modes remain available. |
| v0.9 | Added a 60-second 4-FSK and 8-FSK speed test with two packet sizes and useful bytes per second. The receiver recognizes either test automatically. Image modes are unchanged. |
| v0.8 | Two-phone sound calibration with eight tone levels and 75 packet tests. Existing image protocols are unchanged. |
| v0.7.2 | Android 8.0 and 8.1 support with sampled photo decoding and EXIF orientation handling. One APK for API 26 and newer. |
| v0.7.1 | Reference WAV playback, WAV export and Android buffer underrun count |
| v0.7 | Four-tone warm-up, bass filtering and separate packet counters |
| v0.6 | Robust digital mode with four tones and a repair block |
| v0.5 | JPEG strips and the first digital modem |
| v0.4 | Adaptive image dimensions and selectable resolution |
| v0.3 | Analog two-pass transfer and microphone diagnostics |

## Preparing another version

1. Change the version name and increment the Android version code in both AndroidManifest.xml and build.gradle.kts. Keep the values identical.
2. Run the modem checks in README.md. Build the APK and verify its signature. Document physical tests separately from simulations.
3. Update this file. Review staged files and keep signing keys, local toolchains, personal images and recorded audio outside Git.
4. Commit the source changes to main. Tag the tested commit with an annotated version tag such as v0.8. Push main and the new tag.
5. For a downloadable release, attach the locally signed APK to the matching GitHub Release. Check that it uses the same signing certificate as the previous build. GitHub Actions debug builds use temporary signing keys.
