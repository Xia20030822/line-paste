$ErrorActionPreference = 'Stop'
# Rebuild LinePaste Android APK without Gradle (aapt2 + javac + d8 + zipalign + apksigner).
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$bt = "C:\Android\Sdk\build-tools\36.0.0"
$androidJar = "C:\Android\Sdk\platforms\android-34\android.jar"
$outApk = Join-Path $root "release\鹊可の梗力收购工具-v1.3.0.apk"
New-Item -ItemType Directory -Force -Path (Join-Path $root "release") | Out-Null
Set-Location $root

Remove-Item -Recurse -Force build -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path build\classes, build\dex, build\gen | Out-Null

& "$bt\aapt2.exe" compile --dir res -o build\res.zip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link -o build\base.apk -I $androidJar --manifest AndroidManifest.xml `
  --min-sdk-version 23 --target-sdk-version 34 --version-code 4 --version-name 1.3.0 `
  --java build\gen build\res.zip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

$sources = @(Get-ChildItem src -Recurse -Filter *.java | ForEach-Object FullName)
$sources += @(Get-ChildItem build\gen -Recurse -Filter *.java | ForEach-Object FullName)
& javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath $androidJar -d build\classes @sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classes = Get-ChildItem build\classes -Recurse -Filter *.class | ForEach-Object FullName
& "$bt\d8.bat" --release --min-api 23 --lib $androidJar --output build\dex @classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$root\build\base.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$root\build\dex\classes.dex", "classes.dex",
  [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

& "$bt\zipalign.exe" -f -p 4 build\base.apk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if (-not (Test-Path "$root\linepaste.keystore")) {
  & keytool -genkeypair -keystore "$root\linepaste.keystore" -alias linepaste -keyalg RSA -keysize 2048 `
    -validity 10000 -storepass linepaste2026 -keypass linepaste2026 `
    -dname "CN=LinePaste, OU=Android, O=LinePaste, C=CN"
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

& "$bt\apksigner.bat" sign --ks "$root\linepaste.keystore" --ks-pass pass:linepaste2026 `
  --key-pass pass:linepaste2026 --v1-signing-enabled true --v2-signing-enabled true `
  --out $outApk build\aligned.apk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& "$bt\apksigner.bat" verify --verbose $outApk
"Built: $outApk"