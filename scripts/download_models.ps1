<#
.SYNOPSIS
    Downloads offline speech models for WordWhisper from official
    k2-fsa/sherpa-onnx GitHub releases into app/src/main/assets/models/.

.DESCRIPTION
    Downloads:
      1. silero_vad.onnx (~644 KB)
      2. An offline quantized English ASR model:
         - "parakeet" (default): sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8 (~99 MB)
         - "base.en": sherpa-onnx-whisper-base.en (~199 MB)
         - "tiny.en": sherpa-onnx-whisper-tiny.en (~118 MB)

    Models are gitignored under app/src/main/assets/models/ and must never be committed.

.PARAMETER Model
    English ASR model variant to download: "parakeet" (default), "base.en", or "tiny.en".

.PARAMETER Force
    Re-download and overwrite existing model files.
#>
[CmdletBinding()]
param(
    [ValidateSet("parakeet", "base.en", "tiny.en")]
    [string]$Model = "parakeet",
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$ModelsDir = Join-Path $RepoRoot "app\src\main\assets\models"

$VadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
$VadDest = Join-Path $ModelsDir "silero_vad.onnx"

switch ($Model) {
    "parakeet" {
        $ArchiveName = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2"
        $ExtractedFolder = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8"
        $TargetDir = Join-Path $ModelsDir "parakeet-tdt-ctc-110m-en"
        $RequiredFiles = @("model.int8.onnx", "tokens.txt")
    }
    "base.en" {
        $ArchiveName = "sherpa-onnx-whisper-base.en.tar.bz2"
        $ExtractedFolder = "sherpa-onnx-whisper-base.en"
        $TargetDir = Join-Path $ModelsDir "whisper-base.en"
        $RequiredFiles = @("base.en-encoder.int8.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt")
    }
    "tiny.en" {
        $ArchiveName = "sherpa-onnx-whisper-tiny.en.tar.bz2"
        $ExtractedFolder = "sherpa-onnx-whisper-tiny.en"
        $TargetDir = Join-Path $ModelsDir "whisper-tiny.en"
        $RequiredFiles = @("tiny.en-encoder.int8.onnx", "tiny.en-decoder.int8.onnx", "tiny.en-tokens.txt")
    }
}

$ModelUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$ArchiveName"

New-Item -ItemType Directory -Force -Path $ModelsDir | Out-Null
New-Item -ItemType Directory -Force -Path $TargetDir | Out-Null

# 1. Silero VAD model
if (-not $Force -and (Test-Path $VadDest) -and ((Get-Item $VadDest).Length -gt 0)) {
    Write-Host "Silero VAD already present: $VadDest" -ForegroundColor Green
} else {
    Write-Host "Downloading silero_vad.onnx..." -ForegroundColor Cyan
    Invoke-WebRequest -Uri $VadUrl -OutFile $VadDest -UseBasicParsing
    if ((Get-Item $VadDest).Length -le 0) {
        throw "Downloaded silero_vad.onnx is empty."
    }
    Write-Host "Saved: $VadDest" -ForegroundColor Green
}

# 2. Offline English ASR model
$AllPresent = $true
foreach ($file in $RequiredFiles) {
    $path = Join-Path $TargetDir $file
    if (-not (Test-Path $path) -or ((Get-Item $path).Length -le 0)) {
        $AllPresent = $false
        break
    }
}

if (-not $Force -and $AllPresent) {
    Write-Host "Model '$Model' already present: $TargetDir" -ForegroundColor Green
} else {
    if (-not (Get-Command tar -ErrorAction SilentlyContinue)) {
        throw "tar executable not found on PATH. Windows 10/11 includes tar.exe in System32."
    }

    $TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("wordwhisper-models-" + [Guid]::NewGuid().ToString("N"))
    New-Item -ItemType Directory -Force -Path $TempDir | Out-Null

    try {
        $ArchivePath = Join-Path $TempDir $ArchiveName
        Write-Host "Downloading $ArchiveName..." -ForegroundColor Cyan
        Invoke-WebRequest -Uri $ModelUrl -OutFile $ArchivePath -UseBasicParsing

        Write-Host "Extracting required files for '$Model'..." -ForegroundColor Cyan
        & tar -xjf $ArchivePath -C $TempDir
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to extract $ArchivePath (tar exit code $LASTEXITCODE)."
        }

        $ExtractedDir = Join-Path $TempDir $ExtractedFolder
        foreach ($file in $RequiredFiles) {
            $src = Join-Path $ExtractedDir $file
            if (-not (Test-Path $src)) {
                throw "Expected file missing from archive: $src"
            }
            $dst = Join-Path $TargetDir $file
            Copy-Item -Path $src -Destination $dst -Force
            if ((Get-Item $dst).Length -le 0) {
                throw "Extracted file is empty: $dst"
            }
            Write-Host "Saved: $dst" -ForegroundColor Green
        }
    } finally {
        if (Test-Path $TempDir) {
            Remove-Item -Path $TempDir -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

Write-Host "`nDone. Model assets are ready under $ModelsDir (ASR: $Model)" -ForegroundColor Green
Write-Host "Optional: run 'python scripts\build_offline_dict.py' for the bundled offline English dictionary."
Write-Host "Next: rebuild/reinstall the app so assets/models/ is packaged into the APK."
