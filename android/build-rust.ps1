param(
    [switch]$Release
)

$ErrorActionPreference = "Stop"

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$ndkRoot = Join-Path $sdk "ndk"
if (-not (Test-Path $ndkRoot)) {
    throw "Android NDK not found under $ndkRoot"
}
$ndk = (Get-ChildItem $ndkRoot | Sort-Object Name -Descending | Select-Object -First 1).FullName
$bin = Join-Path $ndk "toolchains\llvm\prebuilt\windows-x86_64\bin"
if (-not (Test-Path $bin)) {
    throw "NDK LLVM toolchain not found at $bin"
}

$profileFlag = if ($Release) { "--release" } else { "" }
$profileDir = if ($Release) { "release" } else { "debug" }

$targets = @(
    @{ Triple = "aarch64-linux-android"; Abi = "arm64-v8a"; Clang = "aarch64-linux-android26-clang.cmd"; EnvKey = "AARCH64_LINUX_ANDROID" },
    @{ Triple = "x86_64-linux-android";  Abi = "x86_64";    Clang = "x86_64-linux-android26-clang.cmd";  EnvKey = "X86_64_LINUX_ANDROID" }
)

$repoRoot = Split-Path -Parent $PSScriptRoot
$rustDir = Join-Path $repoRoot "rust"
$jniLibs = Join-Path $PSScriptRoot "app\src\main\jniLibs"

Push-Location $rustDir
try {
    foreach ($t in $targets) {
        $linker = Join-Path $bin $t.Clang
        $ar = Join-Path $bin "llvm-ar.exe"
        if (-not (Test-Path $linker)) {
            throw "Missing NDK linker: $linker"
        }
        Set-Item -Path "Env:CARGO_TARGET_$($t.EnvKey)_LINKER" -Value $linker
        Set-Item -Path "Env:CC_$($t.Triple.Replace('-', '_'))" -Value $linker
        Set-Item -Path "Env:AR_$($t.Triple.Replace('-', '_'))" -Value $ar
        Write-Host "Building violetwire-core for $($t.Triple) ($profileDir)..."
        if ($Release) {
            cargo build -p violetwire-core --target $t.Triple --release
        } else {
            cargo build -p violetwire-core --target $t.Triple
        }
        if ($LASTEXITCODE -ne 0) {
            throw "cargo build failed for $($t.Triple)"
        }
        $src = Join-Path $rustDir "target\$($t.Triple)\$profileDir\libvioletwire_core.so"
        $dstDir = Join-Path $jniLibs $t.Abi
        New-Item -ItemType Directory -Force -Path $dstDir | Out-Null
        Copy-Item -Force $src (Join-Path $dstDir "libvioletwire_core.so")
        Write-Host "Copied -> $dstDir\libvioletwire_core.so"
    }
} finally {
    Pop-Location
}
