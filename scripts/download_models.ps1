<#
.SYNOPSIS
    Downloads offline speech models for WordWhisper (Milestone 2) from official
    k2-fsa/sherpa-onnx GitHub releases into app/src/main/assets/models/.

.DESCRIPTION
    Downloads:
      1. silero_vad.onnx (~644 KB)
      2. sherpa-onnx-whisper-tiny.en.tar.bz2 (~118 MB), extracting only the
         int8 encoder, int8 decoder, and tokens file.

    Models are gitignored under app/src/main/assets/models/ and must never be committed.
#>
[CmdletBinding()]
param(
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$ModelsDir = Join-Path $RepoRoot "app\src\main\assets\models"
$WhisperDir = Join-Path $ModelsDir "whisper-tiny.en"

$VadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
$VadDest = Join-Path $ModelsDir "silero_vad.onnx"

$WhisperArchiveName = "sherpa-onnx-whisper-tiny.en.tar.bz2"
$WhisperUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$WhisperArchiveName"
$WhisperRequiredFiles = @(
    "tiny.en-encoder.int8.onnx",
    "tiny.en-decoder.int8.onnx",
    "tiny.en-tokens.txt"
)

New-Item -ItemType Directory -Force -Path $ModelsDir | Out-Null
New-Item -ItemType Directory -Force -Path $WhisperDir | Out-Null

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

# 2. Whisper tiny.en (int8)
$AllWhisperPresent = $true
foreach ($file in $WhisperRequiredFiles) {
    $path = Join-Path $WhisperDir $file
    if (-not (Test-Path $path) -or ((Get-Item $path).Length -le 0)) {
        $AllWhisperPresent = $false
        break
    }
}

if (-not $Force -and $AllWhisperPresent) {
    Write-Host "Whisper tiny.en (int8) already present: $WhisperDir" -ForegroundColor Green
} else {
    if (-not (Get-Command tar -ErrorAction SilentlyContinue)) {
        throw "tar executable not found on PATH. Windows 10/11 includes tar.exe in System32."
    }

    $TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("wordwhisper-models-" + [Guid]::NewGuid().ToString("N"))
    New-Item -ItemType Directory -Force -Path $TempDir | Out-Null

    try {
        $ArchivePath = Join-Path $TempDir $WhisperArchiveName
        Write-Host "Downloading $WhisperArchiveName (~118 MB)..." -ForegroundColor Cyan
        Invoke-WebRequest -Uri $WhisperUrl -OutFile $ArchivePath -UseBasicParsing

        Write-Host "Extracting int8 encoder, decoder, and tokens..." -ForegroundColor Cyan
        & tar -xjf $ArchivePath -C $TempDir
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to extract $ArchivePath (tar exit code $LASTEXITCODE)."
        }

        $ExtractedDir = Join-Path $TempDir "sherpa-onnx-whisper-tiny.en"
        foreach ($file in $WhisperRequiredFiles) {
            $src = Join-Path $ExtractedDir $file
            if (-not (Test-Path $src)) {
                throw "Expected file missing from archive: $src"
            }
            $dst = Join-Path $WhisperDir $file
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

Write-Host "`nDone. Model assets are ready under $ModelsDir" -ForegroundColor Green
Write-Host "Next: rebuild/reinstall the app so assets/models/ is packaged into the APK."
