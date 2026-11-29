@echo off
setlocal
title Mirrly TG Proxy - Worker Deployer

where powershell.exe >nul 2>&1
if %errorlevel% neq 0 (
    echo [X] Error: PowerShell not found in system.
    pause
    exit /b 1
)

set "MIRRLY_BAT_DIR=%~dp0"

if exist "%~dp0deploy.ps1" (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0deploy.ps1"
    goto :finish
)

set "EXPECTED_DEPLOY_PS1_SHA256=270F90F521ECC28C9FA0FD3B4BFDC96FD8B2EE11264B926D267DCB36E7496665"
set "DEPLOY_PS1_URL=https://raw.githubusercontent.com/joycecurcirt539-dot/Mirrly-TG-Proxy/main/tools/deploy-worker/deploy.ps1"

powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; $tmp = [IO.Path]::Combine([IO.Path]::GetTempPath(), 'mirrly-deploy-' + [Guid]::NewGuid().ToString('N') + '.ps1'); $rc = 1; try { Invoke-WebRequest -UseBasicParsing -Uri $env:DEPLOY_PS1_URL -OutFile $tmp; $actual = (Get-FileHash -Algorithm SHA256 -Path $tmp).Hash.ToUpperInvariant(); $expected = $env:EXPECTED_DEPLOY_PS1_SHA256.ToUpperInvariant(); if ($actual -ne $expected) { Write-Error ('SHA-256 verification failed! Expected: ' + $expected + ' Actual: ' + $actual); exit 1 }; & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $tmp; $rc = if ($null -ne $LASTEXITCODE) { $LASTEXITCODE } else { 0 } } finally { Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue }; exit $rc"

:finish
set "EXIT_CODE=%errorlevel%"
if %EXIT_CODE% neq 0 (
    echo.
    echo [!] Finished with exit code %EXIT_CODE%.
    echo.
    pause
)
exit /b %EXIT_CODE%