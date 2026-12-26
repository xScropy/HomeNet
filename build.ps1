# Builds dist\HomeNet.exe and dist\HomeNet.apk. Tools: .NET 10 SDK, JDK 21, Android SDK 36.
param([string]$Tools="$HOME\devtools",[ValidateSet('all','windows','android')][string]$Only='all')
$ErrorActionPreference='Stop'; $root=$PSScriptRoot
# Libraries live beside the tools, so the whole folder can sit on any drive.
$env:GRADLE_USER_HOME="$Tools\cache\gradle"; $env:NUGET_PACKAGES="$Tools\cache\nuget"
New-Item -ItemType Directory -Force "$root\dist" | Out-Null
if($Only -ne 'android'){
  & "$Tools\dotnet\dotnet.exe" publish "$root\windows\App" -c Release -r win-x64 --self-contained -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=none -o "$root\windows\App\bin\publish" --nologo -v q
  if($LASTEXITCODE){throw 'Windows build failed'}
  Copy-Item "$root\windows\App\bin\publish\HomeNet.exe" "$root\dist\HomeNet.exe" -Force
  Compress-Archive "$root\dist\HomeNet.exe" "$root\dist\HomeNet-Windows.zip" -Force # what the release offers
}
if($Only -ne 'windows'){
  $env:JAVA_HOME="$Tools\jdk21"; $env:ANDROID_HOME="$Tools\android-sdk"; $a="$root\android"
  if(-not (Test-Path "$a\keystore.properties")){
    # Updates install over the old version only when signed with the same key: keep both files.
    $b=New-Object byte[] 24; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); $pw=-join($b|ForEach-Object{$_.ToString('x2')})
    & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keystore "$a\homenet.jks" -storetype PKCS12 -alias homenet -keyalg RSA -keysize 3072 -validity 10950 -storepass $pw -dname 'CN=HomeNet'
    if($LASTEXITCODE){throw 'could not make the signing key'}
    [IO.File]::WriteAllText("$a\keystore.properties","storeFile=homenet.jks`npassword=$pw`n")
  }
  Push-Location $a; try { & .\gradlew.bat :app:assembleRelease "-PbuildRoot=$Tools\b" --console=plain -q; if($LASTEXITCODE){throw 'Android build failed'} } finally { Pop-Location }
  Copy-Item "$Tools\b\app\outputs\apk\release\app-release.apk" "$root\dist\HomeNet.apk" -Force
}
Get-ChildItem "$root\dist" | Select-Object Name,@{n='MB';e={[math]::Round($_.Length/1MB,1)}}
