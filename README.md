# Acoup 0.4

After choosing an image, tap the size button to switch Standard and Detail. Dimensions are rounded to even pixels. Standard caps the long edge at 128 pixels and Detail at 192. For a 16 by 10 image these take about 51 and 102 seconds. The receiver reads the dimensions in each row and checks an 8-bit CRC over the address and size. The 128 by 96 format retains its original v0.3 header. Update both devices for other dimensions.

Use the same APK on both Android 10+ phones. In a quiet room place them about 30 cm apart. Select Receive and Start listening on one, then choose and send an image on the other. Keep both apps visible. Use moderate speaker volume. The sound is audible to anyone nearby and carries the image without encryption.

The first pass duplicates even rows. The second replaces the duplicates with odd rows. If the last row is missed, tap Stop before saving the partial image. Addresses are checked, but color data is analog FM and can be distorted. All rows received does not guarantee fidelity.

## Build
The supplied APK was built using build.ps1 in the original workspace with the adjacent work directory. For a separate checkout use Gradle 8.10.2, Java 17 and Android SDK 35 with gradle assembleDebug at the project root. This alternate Gradle path has not been tested. The debug signing key stays outside the source archive.

## Test
Compile src/Scan.kt, src/InputMonitor.kt and test/ScanTest.kt together with kotlinc -include-runtime -d test.jar and run java -jar test.jar. This exercises the PCM stream with random noise and a damaged row header. Acoustic range, echo, microphone processing and Android UI behavior require phone testing.



