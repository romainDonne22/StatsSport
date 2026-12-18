# Synchronise le cœur Python (../sportdata) dans le projet Android.
# À relancer à chaque modification du package sportdata avant de builder l'APK.
# (Sur Linux : cp -r ../sportdata app/src/main/python/)
$ErrorActionPreference = "Stop"
$src = Join-Path $PSScriptRoot "..\sportdata"
$dst = Join-Path $PSScriptRoot "app\src\main\python\sportdata"
if (-not (Test-Path $src)) { throw "Package source introuvable : $src" }
if (Test-Path $dst) { Remove-Item $dst -Recurse -Force }
Copy-Item $src $dst -Recurse
# Les caches .pyc du PC hôte n'ont pas leur place dans l'APK.
Get-ChildItem $dst -Recurse -Directory -Filter "__pycache__" | Remove-Item -Recurse -Force
Write-Host "OK : sportdata/ copie dans $dst"
