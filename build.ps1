$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
$work = "$PSScriptRoot/../../work"
$deps = if ($env:ACOUP_TOOLS) { $env:ACOUP_TOOLS } else { $work }
$env:JAVA_HOME = (Resolve-Path "$deps/jdk*").Path
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$kotlin = "$deps/kotlinc"
$lib = "$kotlin/lib/kotlin-stdlib.jar"
$tools = "$deps/sdk/build-tools/35.0.0"
$android = "$deps/sdk/platforms/android-35/android.jar"
function Invoke-Checked($program) {
    & $program @args
    if ($LASTEXITCODE) { throw "$program failed" }
}
Invoke-Checked "$kotlin/bin/kotlinc.bat" src -cp $android -d "$work/app.jar"
Invoke-Checked "$tools/aapt2.exe" compile --dir res -o "$work/res.zip"
Invoke-Checked "$tools/aapt2.exe" link -I $android --manifest AndroidManifest.xml -A assets -o "$work/app.apk" "$work/res.zip"
Set-Location $work
Invoke-Checked java -cp "$deps/r8.jar" com.android.tools.r8.D8 --min-api 29 --lib $android app.jar $lib
Invoke-Checked jar uf app.apk classes.dex
Invoke-Checked "$tools/zipalign.exe" -f 4 app.apk aligned.apk
if (!(Test-Path "$deps/debug.jks")) {
    Invoke-Checked keytool -genkeypair -keystore "$deps/debug.jks" -storepass android -keypass android -alias debug -keyalg RSA -validity 3650 -dname CN=Acoup
}
$out = "$PSScriptRoot/../Acoup.apk"
Invoke-Checked java -jar "$tools/lib/apksigner.jar" sign --ks "$deps/debug.jks" --ks-pass pass:android --out $out aligned.apk
Invoke-Checked java -jar "$tools/lib/apksigner.jar" verify --verbose $out

