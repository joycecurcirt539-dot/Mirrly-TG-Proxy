<#
.SYNOPSIS
    Mirrly TG Proxy — Автоматический деплой персонального Cloudflare Worker.
    Самодостаточный скрипт: JS-код воркера и генератор QR-кода вшиты внутрь.
    Поддерживает отмену операции на клавишу Escape на любом шаге.
#>

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# Файл истории воркеров сохраняется рядом со скриптом
$BatDir = $env:MIRRLY_BAT_DIR
if (-not $BatDir -or -not (Test-Path $BatDir)) {
    if ($PSScriptRoot -and (Test-Path $PSScriptRoot)) {
        $BatDir = $PSScriptRoot
    } else {
        $BatDir = [Environment]::GetFolderPath("MyDocuments")
    }
}
$HistoryFile = Join-Path $BatDir "mirrly_workers.txt"
$global:CachedCfAccount = "Не авторизован"
$CachedCfAccount = "Не авторизован"
$WranglerVersion = "latest"
$global:WranglerVersion = "latest"
$env:WRANGLER_VERSION = "latest"

# ── Оптимизированный вызов Wrangler с локальным кэшированием ──────────────────

function Invoke-Wrangler {
    param([Parameter(ValueFromRemainingArguments=$true)][string[]]$WranglerArgs)
    
    # 1. Если глобально установлен wrangler — используем его напрямую (0.5s)
    if (Get-Command wrangler -ErrorAction SilentlyContinue) {
        return & wrangler @WranglerArgs 2>&1
    }
    
    # 2. Иначе используем npx с кэшем
    $ver = if ($global:WranglerVersion) { $global:WranglerVersion } elseif ($env:WRANGLER_VERSION) { $env:WRANGLER_VERSION } else { "latest" }
    return & npx -y --prefer-offline "wrangler@$ver" @WranglerArgs 2>&1
}

# ── Человекочитаемая диагностика ошибок Cloudflare ───────────────────────────

function Format-CloudflareError([string]$RawOutput) {
    if (-not $RawOutput) { return }

    Write-Host "`n  ╔══════════════════════════════════════════════════════════════════╗" -ForegroundColor Yellow
    Write-Host "  ║                     Диагностика ошибки                           ║" -ForegroundColor Yellow
    Write-Host "  ╚══════════════════════════════════════════════════════════════════╝" -ForegroundColor Yellow

    if ($RawOutput -match "10021|10000|limit reached|rate limit|100,?000 requests|exceeded|exceeded limits") {
        Write-Host "  [!] Причина: Исчерпан суточный лимит бесплатного тарифа (100 000 req/day)." -ForegroundColor Yellow
        Write-Host "  [?] Рекомендация: Выберите пункт [7] в меню, чтобы переключиться на" -ForegroundColor Cyan
        Write-Host "      запасной аккаунт Cloudflare, или дождитесь сброса лимита в 00:00 UTC.`n" -ForegroundColor Cyan
    }
    elseif ($RawOutput -match "Token has expired|Invalid access token|10001|Authentication error|User is not logged in|logged out") {
        Write-Host "  [!] Причина: Истек токен авторизации Cloudflare." -ForegroundColor Yellow
        Write-Host "  [?] Рекомендация: Выберите пункт [7] «Сменить аккаунт Cloudflare»" -ForegroundColor Cyan
        Write-Host "      для повторного входа в браузерный профиль.`n" -ForegroundColor Cyan
    }
    elseif ($RawOutput -match "Account Suspended|Account is blocked|10008|10014|Forbidden|Billing") {
        Write-Host "  [!] Причина: Аккаунт Cloudflare заблокирован или временно ограничен." -ForegroundColor Yellow
        Write-Host "  [?] Рекомендация: Проверьте статус профиля на dash.cloudflare.com" -ForegroundColor Cyan
        Write-Host "      или переключитесь на запасной аккаунт (пункт [7]).`n" -ForegroundColor Cyan
    }
    elseif ($RawOutput -match "already exists|subdomain.*taken|10013") {
        Write-Host "  [!] Причина: Воркер или поддомен с таким именем уже существует." -ForegroundColor Yellow
        Write-Host "  [?] Рекомендация: Выберите пункт [1] (авто-имя) или укажите другое" -ForegroundColor Cyan
        Write-Host "      уникальное имя в пункте [2].`n" -ForegroundColor Cyan
    }
    elseif ($RawOutput -match "ETIMEDOUT|ENOTFOUND|ECONNRESET|fetch failed|Could not resolve host|timeout") {
        Write-Host "  [!] Причина: Ошибка сетевого соединения с серверами Cloudflare (api.cloudflare.com)." -ForegroundColor Yellow
        Write-Host "  [?] Рекомендация: Проверьте интернет-соединение или VPN и повторите попытку.`n" -ForegroundColor Cyan
    }
    else {
        Write-Host "  [!] Обнаружена непредвиденная ошибка Cloudflare API." -ForegroundColor Yellow
        Write-Host "  [?] Проверьте текст логов выше или попробуйте сменить имя воркера.`n" -ForegroundColor Cyan
    }
}

# ── Вспомогательные функции ввода с поддержкой Escape ────────────────────────

function Read-LineOrEscape([string]$PromptText, [string]$Hint = "(Esc — отмена)") {
    Write-Host $PromptText -NoNewline -ForegroundColor Yellow
    if ($Hint) {
        Write-Host (' ' + $Hint + ': ') -NoNewline -ForegroundColor DarkGray
    } else {
        Write-Host ': ' -NoNewline -ForegroundColor Yellow
    }

    try {
        $inputStr = New-Object System.Text.StringBuilder
        while ($true) {
            $keyInfo = [Console]::ReadKey($true)
            if ($keyInfo.Key -eq [System.ConsoleKey]::Escape) {
                Write-Host "`n  [!] Действие отменено (нажат Esc)." -ForegroundColor DarkYellow
                return $null
            }
            if ($keyInfo.Key -eq [System.ConsoleKey]::Enter) {
                Write-Host ""
                return $inputStr.ToString()
            }
            if ($keyInfo.Key -eq [System.ConsoleKey]::Backspace) {
                if ($inputStr.Length -gt 0) {
                    $null = $inputStr.Remove($inputStr.Length - 1, 1)
                    Write-Host "`b `b" -NoNewline
                }
            }
            elseif (-not [char]::IsControl($keyInfo.KeyChar)) {
                $null = $inputStr.Append($keyInfo.KeyChar)
                Write-Host $keyInfo.KeyChar -NoNewline
            }
        }
    } catch {
        return (Read-Host)
    }
}

function Confirm-ActionOrEscape([string]$PromptText) {
    Write-Host $PromptText -ForegroundColor Yellow
    Write-Host "  Нажмите [Enter] для продолжения или [Esc] для отмены... " -NoNewline -ForegroundColor DarkGray
    try {
        while ($true) {
            $keyInfo = [Console]::ReadKey($true)
            if ($keyInfo.Key -eq [System.ConsoleKey]::Escape) {
                Write-Host "`n  [!] Операция отменена пользователем.`n" -ForegroundColor DarkYellow
                return $false
            }
            if ($keyInfo.Key -eq [System.ConsoleKey]::Enter -or $keyInfo.Key -eq [System.ConsoleKey]::Spacebar) {
                Write-Host "`n"
                return $true
            }
        }
    } catch {
        return $true
    }
}

function Wait-ReturnToMenu {
    Write-Host "`n  Нажмите любую клавишу (или Esc) для возврата в меню..." -ForegroundColor DarkGray
    try {
        $null = [Console]::ReadKey($true)
    } catch {
        $null = Read-Host
    }
}

# ── Функция вывода шапки и профиля Cloudflare ────────────────────────────────

function Show-Banner {
    Clear-Host
    Write-Host ""
    Write-Host "  ╔══════════════════════════════════════════════════════════════════╗" -ForegroundColor Cyan
    Write-Host "  ║                Mirrly TG Proxy — Worker Deployer                 ║" -ForegroundColor White
    Write-Host "  ║   Автоматическое создание и деплой узлов Cloudflare (MTProto)    ║" -ForegroundColor DarkCyan
    Write-Host "  ╚══════════════════════════════════════════════════════════════════╝" -ForegroundColor Cyan
    
    if ($global:CachedCfAccount -and $global:CachedCfAccount -ne "Не авторизован") {
        Write-Host "  [Аккаунт: " -NoNewline -ForegroundColor DarkGray
        Write-Host "$($global:CachedCfAccount)" -NoNewline -ForegroundColor Green
        Write-Host "]" -ForegroundColor DarkGray
    } else {
        Write-Host "  [Статус: " -NoNewline -ForegroundColor DarkGray
        Write-Host "Не авторизован (вход при деплое)" -NoNewline -ForegroundColor Yellow
        Write-Host "]" -ForegroundColor DarkGray
    }
    Write-Host ""
}

function Refresh-CloudflareAccount {
    try {
        $whoami = Invoke-Wrangler whoami
        $isAuthed = $whoami | Select-String -Pattern "You are logged in" -Quiet
        if ($isAuthed) {
            $accountLine = ($whoami | Select-String "Account Name|Account ID|Email" | Select-Object -First 1)
            if ($accountLine) {
                $global:CachedCfAccount = $accountLine.ToString().Trim()
            } else {
                $global:CachedCfAccount = "Авторизован"
            }
        } else {
            $global:CachedCfAccount = "Не авторизован"
        }
    } catch {
        $global:CachedCfAccount = "Не авторизован"
    }
}

# ── Проверка и автоустановка Node.js ─────────────────────────────────────────

function Check-NodeJs {
    try {
        $ver = (node --version 2>$null)
        if ($ver) { return $true }
    } catch {}

    $commonNodePaths = @(
        "$env:ProgramFiles\nodejs",
        "${env:ProgramFiles(x86)}\nodejs",
        "$env:LOCALAPPDATA\Programs\nodejs"
    )
    foreach ($p in $commonNodePaths) {
        if ($p -and (Test-Path "$p\node.exe")) {
            $env:Path = "$p;$env:Path"
            try {
                $ver = (node --version 2>$null)
                if ($ver) { return $true }
            } catch {}
        }
    }

    Show-Banner
    Write-Host "  [*] Node.js не обнаружен. Выполняется автоматическая установка..." -ForegroundColor Cyan

    $hasWinget = (Get-Command winget -ErrorAction SilentlyContinue) -ne $null
    if ($hasWinget) {
        Write-Host "  [*] Запуск автоматической установки Node.js LTS через winget..." -ForegroundColor Yellow
        try {
            $proc = Start-Process winget -ArgumentList "install OpenJS.NodeJS.LTS --silent --accept-package-agreements --accept-source-agreements" -NoNewWindow -Wait -PassThru
            
            # Мгновенно обновляем PATH из реестра
            $machinePath = [System.Environment]::GetEnvironmentVariable("Path", "Machine")
            $userPath = [System.Environment]::GetEnvironmentVariable("Path", "User")
            $env:Path = "$machinePath;$userPath;$env:Path"

            foreach ($p in $commonNodePaths) {
                if ($p -and (Test-Path "$p\node.exe")) {
                    $env:Path = "$p;$env:Path"
                }
            }
            
            $verAfter = (node --version 2>$null)
            if ($verAfter) {
                Write-Host "  [OK] Node.js ($verAfter) успешно установлен и обнаружен!`n" -ForegroundColor Green
                Start-Sleep -Seconds 1
                return $true
            }
        } catch {}
    }

    Write-Host "  [!] Автоматическая установка не удалась. Открываем сайт nodejs.org..." -ForegroundColor Yellow
    Start-Process "https://nodejs.org/"
    Write-Host "  После установки Node.js перезапустите скрипт.`n" -ForegroundColor DarkGray
    Read-Host "  Нажмите Enter для выхода..."
    exit 1
}

# ── Встроенный JS-генератор QR-кода ──────────────────────────────────────────

function Show-QrCode([string]$Text) {
    if (-not $Text) { return }
    
    $qrScript = @'
function generateQR(text) {
    const PAD0 = 0xEC, PAD1 = 0x11;
    const EXP = new Uint8Array(256), LOG = new Uint8Array(256);
    for (let i = 0, x = 1; i < 255; i++) { EXP[i] = x; LOG[x] = i; x = (x << 1) ^ (x >= 128 ? 0x11D : 0); }
    EXP[255] = EXP[0];
    function glog(n) { return LOG[n]; }
    function gexp(n) { while (n < 0) n += 255; while (n >= 256) n -= 255; return EXP[n]; }
    function polyMul(p1, p2) {
        const res = new Uint8Array(p1.length + p2.length - 1);
        for (let i = 0; i < p1.length; i++) for (let j = 0; j < p2.length; j++) res[i + j] ^= gexp(glog(p1[i]) + glog(p2[j]));
        return res;
    }
    function getGenPoly(n) {
        let g = new Uint8Array([1]);
        for (let i = 0; i < n; i++) g = polyMul(g, new Uint8Array([1, gexp(i)]));
        return g;
    }
    function calcEc(data, ecWords) {
        const gen = getGenPoly(ecWords), msg = new Uint8Array(data.length + ecWords);
        msg.set(data, 0);
        for (let i = 0; i < data.length; i++) {
            const coef = msg[i];
            if (coef !== 0) for (let j = 0; j < gen.length; j++) msg[i + j] ^= gexp(glog(gen[j]) + glog(coef));
        }
        return msg.slice(data.length);
    }
    const ECC = [
        null,
        [[26,7,1,19,0,0],[26,10,1,16,0,0],[26,13,1,13,0,0],[26,17,1,9,0,0]],
        [[44,10,1,34,0,0],[44,16,1,28,0,0],[44,22,1,22,0,0],[44,28,1,16,0,0]],
        [[70,15,1,55,0,0],[70,26,1,44,0,0],[70,18,2,17,0,0],[70,22,2,13,0,0]],
        [[100,20,1,80,0,0],[100,18,2,32,0,0],[100,26,2,24,0,0],[100,16,4,9,0,0]],
        [[134,26,1,108,0,0],[134,24,2,43,0,0],[134,18,2,15,2,16],[134,22,2,11,2,12]],
        [[172,18,2,68,0,0],[172,16,4,27,0,0],[172,24,4,19,0,0],[172,28,4,15,0,0]],
        [[196,20,2,78,0,0],[196,18,4,31,0,0],[196,18,2,14,4,15],[196,26,4,13,1,14]],
        [[242,24,2,97,0,0],[242,22,2,38,2,39],[242,22,4,18,2,19],[242,26,4,14,2,15]],
        [[292,30,2,116,0,0],[292,22,3,36,2,37],[292,20,4,16,4,17],[292,24,4,12,4,13]],
        [[346,18,2,68,2,69],[346,26,4,43,1,44],[346,24,6,19,2,20],[346,28,6,15,2,16]]
    ];
    const ALIGN = [[],[],[6,18],[6,22],[6,26],[6,30],[6,34],[6,22,38],[6,24,42],[6,26,46],[6,28,50]];
    const FMT_L = [0x77C4,0x72F3,0x7DAA,0x789D,0x662F,0x6318,0x6C41,0x6976];

    const utf8 = Buffer.from(text, 'utf8');
    let ver = 1, cap = 0, ecLevel = 0;
    for (let v = 1; v < ECC.length; v++) {
        const inf = ECC[v][ecLevel];
        const c = inf[2] * inf[3] + inf[4] * inf[5];
        if (c * 8 >= 4 + (v <= 9 ? 8 : 16) + (utf8.length * 8)) { ver = v; cap = c; break; }
    }

    const bits = [];
    function put(v, l) { for (let i = l - 1; i >= 0; i--) bits.push((v >> i) & 1); }
    put(0b0100, 4);
    put(utf8.length, ver <= 9 ? 8 : 16);
    for (let i = 0; i < utf8.length; i++) put(utf8[i], 8);
    const capBits = cap * 8;
    put(0, Math.min(4, capBits - bits.length));
    while (bits.length % 8 !== 0) bits.push(0);
    let p = 0xEC;
    while (bits.length < capBits) { put(p, 8); p = (p === 0xEC) ? 0x11 : 0xEC; }

    const dataBytes = new Uint8Array(bits.length / 8);
    for (let i = 0; i < dataBytes.length; i++) {
        let b = 0; for (let j = 0; j < 8; j++) b = (b << 1) | bits[i * 8 + j];
        dataBytes[i] = b;
    }

    const inf = ECC[ver][ecLevel];
    const ecWords = inf[1], g1B = inf[2], g1D = inf[3], g2B = inf[4], g2D = inf[5];
    const totB = g1B + g2B, bData = [], bEc = [];
    let off = 0;
    for (let b = 0; b < totB; b++) {
        const sz = (b < g1B) ? g1D : g2D;
        const d = dataBytes.slice(off, off + sz);
        off += sz; bData.push(d); bEc.push(calcEc(d, ecWords));
    }

    const stream = new Uint8Array(inf[0]);
    let ptr = 0, maxD = Math.max(g1D, g2D);
    for (let i = 0; i < maxD; i++) for (let b = 0; b < totB; b++) if (i < bData[b].length) stream[ptr++] = bData[b][i];
    for (let i = 0; i < ecWords; i++) for (let b = 0; b < totB; b++) stream[ptr++] = bEc[b][i];

    const size = ver * 4 + 17;
    const mat = Array.from({ length: size }, () => new Int8Array(size).fill(-1));
    function setM(r, c, v) { if (r >= 0 && r < size && c >= 0 && c < size) mat[r][c] = v ? 1 : 0; }
    function drawF(row, col) {
        for (let r = -1; r <= 7; r++) for (let c = -1; c <= 7; c++) {
            const rr = row + r, cc = col + c;
            if (rr < 0 || rr >= size || cc < 0 || cc >= size) continue;
            if (r === -1 || r === 7 || c === -1 || c === 7) setM(rr, cc, 0);
            else if (r === 0 || r === 6 || c === 0 || c === 6 || (r >= 2 && r <= 4 && c >= 2 && c <= 4)) setM(rr, cc, 1);
            else setM(rr, cc, 0);
        }
    }
    drawF(0, 0); drawF(0, size - 7); drawF(size - 7, 0);
    for (let i = 8; i < size - 8; i++) {
        if (mat[6][i] === -1) mat[6][i] = (i % 2 === 0) ? 1 : 0;
        if (mat[i][6] === -1) mat[i][6] = (i % 2 === 0) ? 1 : 0;
    }
    const al = ALIGN[ver];
    for (let i = 0; i < al.length; i++) for (let j = 0; j < al.length; j++) {
        const r = al[i], c = al[j];
        if (mat[r][c] !== -1) continue;
        for (let dr = -2; dr <= 2; dr++) for (let dc = -2; dc <= 2; dc++) {
            setM(r + dr, c + dc, (Math.max(Math.abs(dr), Math.abs(dc)) === 2 || (dr === 0 && dc === 0)) ? 1 : 0);
        }
    }
    setM(4 * ver + 9, 8, 1);
    for (let i = 0; i < 9; i++) { if (mat[8][i] === -1) mat[8][i] = -2; if (mat[i][8] === -1) mat[i][8] = -2; }
    for (let i = size - 8; i < size; i++) { if (mat[8][i] === -1) mat[8][i] = -2; if (mat[i][8] === -1) mat[i][8] = -2; }

    let bIdx = 0, dir = -1;
    for (let col = size - 1; col > 0; col -= 2) {
        if (col === 6) col--;
        const rows = (dir === -1) ? Array.from({ length: size }, (_, i) => size - 1 - i) : Array.from({ length: size }, (_, i) => i);
        for (const row of rows) for (const c of [col, col - 1]) {
            if (mat[row][c] === -1 || mat[row][c] === -2) {
                let bit = 0;
                if (bIdx < stream.length * 8) {
                    bit = (stream[Math.floor(bIdx / 8)] >> (7 - (bIdx % 8))) & 1;
                    bIdx++;
                }
                mat[row][c] = bit ^ (((row + c) % 2 === 0) ? 1 : 0);
            }
        }
        dir = -dir;
    }

    const fBits = [];
    for (let i = 0; i < 15; i++) fBits.push((FMT_L[0] >> i) & 1);
    const tl = [[8,0],[8,1],[8,2],[8,3],[8,4],[8,5],[8,7],[8,8],[7,8],[5,8],[4,8],[3,8],[2,8],[1,8],[0,8]];
    for (let i = 0; i < 15; i++) mat[tl[i][0]][tl[i][1]] = fBits[i];
    for (let i = 0; i < 8; i++) mat[8][size - 1 - i] = fBits[i];
    for (let i = 0; i < 7; i++) mat[size - 7 + i][8] = fBits[8 + i];

    const q = 1, tot = size + q * 2;
    const grid = Array.from({ length: tot }, () => new Uint8Array(tot).fill(0));
    for (let r = 0; r < size; r++) for (let c = 0; c < size; c++) grid[r + q][c + q] = mat[r][c];
    let out = '\n';
    for (let r = 0; r < tot; r += 2) {
        let line = '  ';
        for (let c = 0; c < tot; c++) {
            const topW = (grid[r][c] === 0), botW = (r + 1 < tot) ? (grid[r + 1][c] === 0) : true;
            line += (topW && botW) ? '█' : (topW ? '▀' : (botW ? '▄' : ' '));
        }
        out += line + '\n';
    }
    return out;
}
const text = process.argv[2];
if (text) console.log(generateQR(text));
'@

    $tmpJs = [System.IO.Path]::Combine([System.IO.Path]::GetTempPath(), "mirrly_qr_" + [System.Guid]::NewGuid().ToString("N") + ".js")
    try {
        [System.IO.File]::WriteAllText($tmpJs, $qrScript, [System.Text.UTF8Encoding]::new($false))
        Write-Host "  Наведите камеру смартфона или сканер в Mirrly TG Proxy:" -ForegroundColor Yellow
        $qrOut = & node $tmpJs "$Text"
        if ($qrOut) {
            Write-Host $qrOut -ForegroundColor White
        }
    } catch {} finally {
        Remove-Item $tmpJs -Force -ErrorAction SilentlyContinue
    }
}

# ── Нормализация имени воркера ───────────────────────────────────────────────

function Normalize-WorkerName([string]$InputName) {
    if (-not $InputName) { return "" }
    $s = $InputName.Trim().ToLower()

    # Транслитерация кириллицы в латиницу
    $cyrMap = @{
        'а'='a'; 'б'='b'; 'в'='v'; 'г'='g'; 'д'='d'; 'е'='e'; 'ё'='yo'; 'ж'='zh';
        'з'='z'; 'и'='i'; 'й'='y'; 'к'='k'; 'л'='l'; 'м'='m'; 'н'='n'; 'о'='o';
        'п'='p'; 'р'='r'; 'с'='s'; 'т'='t'; 'у'='u'; 'ф'='f'; 'х'='h'; 'ц'='ts';
        'ч'='ch'; 'ш'='sh'; 'щ'='sch'; 'ъ'=''; 'ы'='y'; 'ь'=''; 'э'='e'; 'ю'='yu'; 'я'='ya'
    }
    foreach ($k in $cyrMap.Keys) {
        $s = $s.Replace($k, $cyrMap[$k])
    }

    # Замена всех спецсимволов, знаков препинания и пробелов на дефис
    $clean = [System.Text.RegularExpressions.Regex]::Replace($s, "[^a-z0-9-]", "-")
    $clean = [System.Text.RegularExpressions.Regex]::Replace($clean, "-+", "-")
    $clean = $clean.Trim('-')

    # Ограничение длины имени воркера Cloudflare (макс. 60 символов)
    if ($clean.Length -gt 60) {
        $clean = $clean.Substring(0, 60).TrimEnd('-')
    }

    if (-not $clean) {
        $chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $bytes = New-Object byte[] 6
        $rng.GetBytes($bytes)
        $clean = "mtg-relay-" + (-join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] }))
    }
    return $clean
}

# ── Встроенный JS-код воркера ────────────────────────────────────────────────

$WorkerJsCode = @'
/**
 * Mirrly TG Proxy - Dedicated Cloudflare Worker for Telegram
 * Specifically optimized for Telegram MTProto & SOCKS5 VoIP calls
 * Protected with Telegram Destination & Port Allowlist (Anti-Open-Relay)
 */
import { connect } from 'cloudflare:sockets';

// Telegram IPv4 Subnets (AS44907, AS62041, AS59930, AS62014, AS211157)
const TG_NETWORKS = [
  ['91.108.0.0', 16],       // AS44907
  ['149.154.160.0', 20],    // AS62041
  ['91.105.192.0', 23],     // AS59930
  ['185.76.151.0', 24],     // AS62014
  ['95.161.64.0', 20]       // AS211157
];

// Telegram IPv6 Subnets
const TG_IPV6_PREFIXES = [
  '2001:b28:f23c:', '2001:b28:f23d:', '2001:b28:f23e:', '2001:b28:f23f:',
  '2001:67c:4e8:',
  '2a0a:f280:', '2a0a:f281:', '2a0a:f282:', '2a0a:f283:',
  '2a0a:f284:', '2a0a:f285:', '2a0a:f286:', '2a0a:f287:'
];

// Telegram Ports (MTProto, SOCKS5, Web, VoIP, CDN)
// Supported Pool: 443 (default primary), 80, 5222, 8080, 8443, 8888, 25
const TG_PORTS = new Set([443, 80, 5222, 8080, 8443, 8888, 25]);

// Telegram Official Domains
const TG_DOMAINS = new Set([
  'telegram.org',
  't.me',
  'telesco.pe',
  'telegram.dog',
  'telegra.ph',
  'cdn-telegram.org',
  'telegram-cdn.org'
]);

const CONNECT_TIMEOUT_MS = 15000;
const MIN_CONNECT_TIMEOUT_MS = 10000;
const MAX_CONNECT_TIMEOUT_MS = 25000;
const MAX_PENDING_WRITE_BYTES = 32 * 1024 * 1024; // 32 MiB Upper Backpressure Limit
const MAX_PENDING_CHUNKS = 1024;
const DOWNLINK_WINDOW_BYTES = 4 * 1024 * 1024; // 4 MiB Wi-Fi default
const MIN_DOWNLINK_WINDOW_BYTES = 1024 * 1024;  // 1 MiB minimum
const MAX_DOWNLINK_WINDOW_BYTES = 8 * 1024 * 1024; // 8 MiB maximum
const DOWNLINK_CHUNK_BYTES = 128 * 1024;
const MIN_DOWNLINK_CHUNK_BYTES = 32 * 1024;
const MAX_DOWNLINK_CHUNK_BYTES = 256 * 1024;

// TCP open timeout for /apiws lazy connect (ms).
// Must be shorter than CONNECT_TIMEOUT_MS to allow fast failure signalling.
const APIWS_TCP_OPEN_TIMEOUT_MS = 12000;

function ipv4ToNumber(ip) {
  const parts = ip.split('.');
  if (parts.length !== 4 || parts.some(part => !/^\d{1,3}$/.test(part) || Number(part) > 255)) return null;
  return parts.reduce((value, part) => ((value << 8) | Number(part)) >>> 0, 0);
}

function extractNat64Ipv4(host) {
  const value = host.trim().toLowerCase();
  if (!value.startsWith('64:ff9b::') && !value.startsWith('0064:ff9b::')) return null;
  const suffix = value.replace(/^(?:00)?64:ff9b::/, '');
  if (/^\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(suffix)) {
    return suffix;
  }
  const hexParts = suffix.split(':');
  if (hexParts.length === 2 && /^[0-9a-f]{1,4}$/.test(hexParts[0]) && /^[0-9a-f]{1,4}$/.test(hexParts[1])) {
    const high = parseInt(hexParts[0], 16);
    const low = parseInt(hexParts[1], 16);
    const b0 = (high >>> 8) & 0xff;
    const b1 = high & 0xff;
    const b2 = (low >>> 8) & 0xff;
    const b3 = low & 0xff;
    return b0 + '.' + b1 + '.' + b2 + '.' + b3;
  }
  return null;
}

function isTelegramHost(host) {
  const value = host.trim().toLowerCase().replace(/\.$/, '');
  const nat64v4 = extractNat64Ipv4(value);
  const targetIp = nat64v4 || value;
  const ip = ipv4ToNumber(targetIp);
  if (ip !== null) {
    return TG_NETWORKS.some(([network, bits]) => {
      const base = ipv4ToNumber(network);
      const mask = (0xffffffff << (32 - bits)) >>> 0;
      return (ip & mask) === (base & mask);
    });
  }
  if (value.includes(':')) return TG_IPV6_PREFIXES.some(prefix => value.startsWith(prefix));
  return TG_DOMAINS.has(value) || [
    '.telegram.org', '.t.me', '.telesco.pe', '.telegram.dog',
    '.telegra.ph', '.cdn-telegram.org', '.telegram-cdn.org'
  ].some(suffix => value.endsWith(suffix));
}

function parseTarget(value) {
  if (!value) return null;
  let host, portText;
  if (value.startsWith('[')) {
    const end = value.indexOf(']');
    if (end < 0 || value[end + 1] !== ':') return null;
    host = value.slice(1, end);
    portText = value.slice(end + 2);
  } else {
    const colon = value.lastIndexOf(':');
    if (colon < 1 || value.indexOf(':') !== colon) {
      if (colon === -1 && value.length > 0) {
        return { host: value, port: 443 };
      }
      return null;
    }
    host = value.slice(0, colon);
    portText = value.slice(colon + 1);
  }
  if (!/^\d{1,5}$/.test(portText)) return null;
  const port = Number(portText);
  return port > 0 && port <= 65535 ? { host, port } : null;
}

function error(message, status) {
  return new Response(message, { status, headers: { 'content-type': 'text/plain; charset=utf-8' } });
}

const UTF8_ENCODER = new TextEncoder();

function timingSafeEqualString(a, b) {
  const bytesA = UTF8_ENCODER.encode(String(a));
  const bytesB = UTF8_ENCODER.encode(String(b));
  const maxLen = Math.max(bytesA.length, bytesB.length);
  let diff = bytesA.length ^ bytesB.length;
  for (let i = 0; i < maxLen; i++) {
    const ba = i < bytesA.length ? bytesA[i] : 0;
    const bb = i < bytesB.length ? bytesB[i] : 0;
    diff |= ba ^ bb;
  }
  return diff === 0;
}

function extractAuthToken(request, url) {
  const headerToken = request.headers.get('X-Mirrly-Token');
  if (headerToken && headerToken.trim().length > 0) {
    return headerToken.trim();
  }
  const authHeader = request.headers.get('Authorization');
  if (authHeader) {
    const match = /^\s*Bearer\s+(.+?)\s*$/i.exec(authHeader);
    if (match && match[1]) {
      return match[1];
    }
  }
  const queryToken = url.searchParams.get('token');
  if (queryToken && queryToken.trim().length > 0) {
    return queryToken.trim();
  }
  return '';
}

function getConfiguredAuthToken(env) {
  return typeof env?.AUTH_TOKEN === 'string' ? env.AUTH_TOKEN.trim() : '';
}

function isAuthorizedRequest(request, env, url) {
  const expectedToken = getConfiguredAuthToken(env);
  if (!expectedToken) return true;
  const providedToken = extractAuthToken(request, url);
  if (!providedToken) return false;
  return timingSafeEqualString(expectedToken, providedToken);
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (!isAuthorizedRequest(request, env, url)) {
      return new Response(JSON.stringify({ ok: false, error: 'Unauthorized' }), {
        status: 401,
        headers: {
          'content-type': 'application/json; charset=utf-8',
          'cache-control': 'no-store'
        }
      });
    }

    // Diagnostics / Port Probe endpoint for testing port latency & filtering
    if (url.pathname === '/probe' || url.pathname === '/diag/port-probe') {
      const hostParam = url.searchParams.get('host') || '149.154.167.50'; // Telegram DC2 default
      const portParam = Number(url.searchParams.get('port') || '443');
      if (!TG_PORTS.has(portParam) || !isTelegramHost(hostParam)) {
        return new Response(JSON.stringify({ ok: false, error: 'Forbidden destination or port' }), {
          status: 403,
          headers: { 'content-type': 'application/json; charset=utf-8' }
        });
      }
      const started = Date.now();
      let probeSocket;
      try {
        probeSocket = connect({ hostname: extractNat64Ipv4(hostParam) || hostParam, port: portParam });
        let timer;
        await Promise.race([
          probeSocket.opened,
          new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('timeout')), 3500); })
        ]);
        clearTimeout(timer);
        const elapsed = Date.now() - started;
        try { await probeSocket.close(); } catch (_) {}
        return new Response(JSON.stringify({
          ok: true,
          port: portParam,
          host: hostParam,
          rtt_ms: elapsed,
          colo: request.cf?.colo || 'Anycast'
        }), {
          status: 200,
          headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }
        });
      } catch (err) {
        try { if (probeSocket) await probeSocket.close(); } catch (_) {}
        return new Response(JSON.stringify({
          ok: false,
          port: portParam,
          host: hostParam,
          error: err?.message || 'probe_failed'
        }), {
          status: 502,
          headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }
        });
      }
    }

    const upgrade = request.headers.get('Upgrade');
    if (!upgrade || upgrade.toLowerCase() !== 'websocket') {
      return new Response(
        JSON.stringify({
          status: "online",
          service: "Mirrly TG Proxy Dedicated Worker",
          security: "Protected Telegram Relay (Allowlist Enforced)",
          auth_required: Boolean(getConfiguredAuthToken(env)),
          compatible: ["Telegram MTProto", "Telegram SOCKS5", "Telegram VoIP Calls"],
          supported_ports: Array.from(TG_PORTS),
          version: "1.2.0",
          edge_colo: request.cf?.colo || "Global Anycast",
          timestamp: new Date().toISOString()
        }, null, 2),
        {
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "no-store, no-cache, must-revalidate"
          }
        }
      );
    }

    if (url.pathname !== '/tcp' && url.pathname !== '/tcp-v2') {
      if (url.pathname !== '/' && url.pathname !== '/apiws') {
        return error('Not found', 404);
      }
    }

    let target = parseTarget(url.searchParams.get('target')) || parseTarget(url.searchParams.get('dst'));
    if (!target) {
      let dstParam = url.searchParams.get('dst') || url.searchParams.get('target');
      if (dstParam) {
        dstParam = dstParam.trim();
        if (dstParam.startsWith('[')) {
          target = parseTarget(dstParam);
          if (!target) {
            const end = dstParam.indexOf(']');
            if (end > 0) {
              target = { host: dstParam.slice(1, end), port: 443 };
            }
          }
        } else if (dstParam.includes(':') && dstParam.indexOf(':') === dstParam.lastIndexOf(':')) {
          target = parseTarget(dstParam);
        } else {
          target = { host: dstParam, port: 443 };
        }
      }
    }
    if (!target) {
      const hostParam = url.searchParams.get('host');
      const portParam = Number(url.searchParams.get('port') || '443');
      if (hostParam && Number.isSafeInteger(portParam) && portParam > 0 && portParam <= 65535) {
        target = { host: hostParam, port: portParam };
      }
    }

    // Support explicit ?port= override for non-443 Telegram DC ports (5222, 8443, etc.)
    // Applied after target host is resolved, so host-only dst= still works.
    if (target) {
      const explicitPort = url.searchParams.get('port');
      if (explicitPort && /^\d{1,5}$/.test(explicitPort)) {
        const p = Number(explicitPort);
        if (p > 0 && p <= 65535) target = { host: target.host, port: p };
      }
    }

    if (!target) return error('Invalid target', 400);
    if (!TG_PORTS.has(target.port) || !isTelegramHost(target.host)) return error('Telegram destination not allowed', 403);

    const flow = url.pathname === '/tcp-v2' && url.searchParams.get('flow') === '1';

    const rawWindow = Number(url.searchParams.get('window'));
    const downlinkWindow = flow
      ? Math.min(Math.max(Number.isFinite(rawWindow) && rawWindow > 0 ? rawWindow : DOWNLINK_WINDOW_BYTES, MIN_DOWNLINK_WINDOW_BYTES), MAX_DOWNLINK_WINDOW_BYTES)
      : Infinity;

    const rawChunk = Number(url.searchParams.get('chunk'));
    const downlinkChunk = Math.min(Math.max(Number.isFinite(rawChunk) && rawChunk > 0 ? rawChunk : DOWNLINK_CHUNK_BYTES, MIN_DOWNLINK_CHUNK_BYTES), MAX_DOWNLINK_CHUNK_BYTES);

    const rawTimeout = Number(url.searchParams.get('timeout'));
    const connectTimeout = Math.min(Math.max(Number.isFinite(rawTimeout) && rawTimeout > 0 ? rawTimeout : CONNECT_TIMEOUT_MS, MIN_CONNECT_TIMEOUT_MS), MAX_CONNECT_TIMEOUT_MS);

    const connectHost = extractNat64Ipv4(target.host) || target.host;

    // 1. Primary Monolithic Transport: /apiws (and / alias)
    //
    // FIX: startTCP() is now async and the write queue awaits tcpOpenPromise
    // before the first writer.write(). This eliminates the race condition where
    // the 64-byte MTProto SOCKS5 init packet was written to the socket writer
    // before the underlying TCP connection to the Telegram DC was confirmed open.
    // On slow mobile networks (LTE/CGNAT) this caused silent data loss and a
    // hung SOCKS5 session with no error signalling to Telegram.
    if (url.pathname === '/apiws' || url.pathname === '/') {
      const [client, server] = Object.values(new WebSocketPair());
      server.binaryType = 'arraybuffer';
      server.accept();

      let tcp = null;
      let writer = null;
      let reader = null;
      let closed = false;
      // Resolves (void) when TCP is open, rejects if open fails/times out.
      let tcpOpenPromise = null;
      let pendingBytes = 0;
      let writes = Promise.resolve();

      const cleanup = (code = 1000, reason = 'Closed') => {
        if (closed) return;
        closed = true;
        try { void tcp?.close().catch(() => {}); } catch (_) {}
        // Release reader lock so the downlink loop can exit cleanly
        try { reader?.releaseLock(); } catch (_) {}
        if (server.readyState === WebSocket.OPEN || server.readyState === WebSocket.CLOSING) {
          try { server.close(code, reason); } catch (_) {}
        }
      };

      // startTCP is async: returns after initiating connect and setting up
      // tcpOpenPromise. The downlink relay loop and the write queue both await
      // tcpOpenPromise to ensure data is only sent after the TCP handshake.
      async function startTCP() {
        if (tcp) return; // Already initialised — idempotent guard
        try {
          tcp = connect({ hostname: connectHost, port: target.port }, { secureTransport: 'off', allowHalfOpen: true });
          writer = tcp.writable.getWriter();
          reader = tcp.readable.getReader();

          // Build a shared promise that both write queue and downlink loop await.
          // The timeout prevents an infinite hang if the DC is unreachable.
          tcpOpenPromise = Promise.race([
            tcp.opened,
            new Promise((_, reject) =>
              setTimeout(() => reject(new Error('tcp_open_timeout')), APIWS_TCP_OPEN_TIMEOUT_MS)
            )
          ]);

          // Non-blocking: handle unexpected TCP close after open
          tcp.closed?.catch(() => cleanup(1011, 'tcp_closed_unexpectedly'));

          // Launch downlink relay: TCP → WebSocket
          ctx.waitUntil((async () => {
            try {
              // Wait for TCP open before reading — avoids reading from a
              // not-yet-connected socket which would immediately return done=true.
              await tcpOpenPromise;
              while (!closed) {
                const { value, done } = await reader.read();
                if (done || closed) break;
                if (!value?.byteLength) continue;
                if (server.readyState !== WebSocket.OPEN) break;

                // Chunk large buffers (> 64 KiB) to match mobile socket buffers and avoid TCP burst loss
                if (value.byteLength > 65536) {
                  for (let offset = 0; offset < value.byteLength && !closed; offset += 65536) {
                    if (server.readyState !== WebSocket.OPEN) break;
                    server.send(value.subarray(offset, Math.min(offset + 65536, value.byteLength)));
                  }
                } else {
                  server.send(value);
                }
              }
            } catch (_) {
              // tcp_open_timeout or read error — cleanup triggered below
            } finally {
              try { reader.releaseLock(); } catch (_) {}
              cleanup(1000, 'tcp_eof');
            }
          })());

        } catch (e) {
          cleanup(1011, 'tcp_connect_failed');
          throw e; // Propagate to the write queue .catch() handler
        }
      }


      server.addEventListener('message', event => {
        if (closed) return;
        const data = event.data instanceof ArrayBuffer
          ? new Uint8Array(event.data)
          : ArrayBuffer.isView(event.data)
            ? new Uint8Array(event.data.buffer, event.data.byteOffset, event.data.byteLength)
            : typeof event.data === 'string'
              ? new TextEncoder().encode(event.data)
              : null;
        if (!data || !data.byteLength) return;

        if (pendingBytes + data.byteLength > MAX_PENDING_WRITE_BYTES) {
          cleanup(1009, 'tcp_backlog_limit');
          return;
        }

        pendingBytes += data.byteLength;
        writes = writes.then(async () => {
          if (closed) return;
          // Ensure TCP socket is created (idempotent)
          await startTCP();
          // KEY FIX: await TCP open confirmation before any write.
          // Without this, the first 64-byte MTProto SOCKS5 init frame arrives
          // at writer.write() while TCP handshake is still in progress.
          // cloudflare:sockets buffers it internally, but on congested paths
          // the handshake can time out and the buffered write is silently dropped.
          if (tcpOpenPromise) await tcpOpenPromise;
          if (!closed && writer) await writer.write(data);
        }).catch(() => {
          cleanup(1011, 'ws_to_tcp_failed');
        }).finally(() => {
          pendingBytes -= data.byteLength;
        });
      });

      server.addEventListener('close', () => cleanup());
      server.addEventListener('error', () => cleanup(1011, 'WebSocket error'));

      return new Response(null, { status: 101, webSocket: client });
    }

    // 2. Fallback Transports: /tcp-v2 (flow-controlled) & /tcp (legacy)
    let tcp;
    try {
      tcp = connect({ hostname: connectHost, port: target.port }, { secureTransport: "off", allowHalfOpen: true });
      let timer;
      try {
        await Promise.race([
          tcp.opened,
          new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('connect timeout')), connectTimeout); })
        ]);
      } finally {
        clearTimeout(timer);
      }
    } catch (_) {
      try { if (tcp) await tcp.close(); } catch (_) {}
      return error('Telegram connection failed', 502);
    }

    const [client, server] = Object.values(new WebSocketPair());
    server.binaryType = 'arraybuffer';
    server.accept();
    const writer = tcp.writable.getWriter();
    const reader = tcp.readable.getReader();
    let closed = false;
    let pendingBytes = 0;
    let pendingChunks = 0;
    let sentBytes = 0;
    let ackedBytes = 0;
    let resume;
    const wake = () => { resume?.(); resume = undefined; };

    const cleanup = (code = 1000, reason = 'Closed') => {
      if (closed) return;
      closed = true;
      wake();
      try { void tcp.close().catch(() => {}); } catch (_) {}
      if (server.readyState === WebSocket.OPEN || server.readyState === WebSocket.CLOSING) {
        try { server.close(code, reason); } catch (_) {}
      }
    };

    // Sequential Promise Queue with Backpressure Enforcement (MAX_PENDING_WRITE_BYTES = 32 MiB)
    let writes = Promise.resolve();
    server.addEventListener('message', event => {
      if (closed) return;
      if (flow && typeof event.data === 'string') {
        const match = /^ack:(\d+)$/.exec(event.data);
        const ack = match ? Number(match[1]) : NaN;
        if (!Number.isSafeInteger(ack)) return cleanup(1002, 'Invalid ack');
        ackedBytes = Math.min(Math.max(ack, ackedBytes), sentBytes);
        wake();
        return;
      }
      const data = event.data instanceof ArrayBuffer
        ? new Uint8Array(event.data)
        : ArrayBuffer.isView(event.data)
          ? new Uint8Array(event.data.buffer, event.data.byteOffset, event.data.byteLength)
          : typeof event.data === 'string'
            ? new TextEncoder().encode(event.data)
            : null;
      if (!data) return cleanup(1003, 'Binary messages required');

      if (pendingChunks >= MAX_PENDING_CHUNKS) {
        cleanup(1008, 'write_queue_overflow');
        return;
      }

      if (pendingBytes + data.byteLength > MAX_PENDING_WRITE_BYTES) {
        cleanup(1009, 'tcp_backlog_limit');
        return;
      }

      pendingChunks++;
      pendingBytes += data.byteLength;
      writes = writes.then(async () => {
        if (!closed) await writer.write(data);
      }).catch(() => {
        cleanup(1011, 'ws_to_tcp_failed');
      }).finally(() => {
        pendingChunks--;
        pendingBytes -= data.byteLength;
      });
    });
    server.addEventListener('close', () => cleanup());
    server.addEventListener('error', () => cleanup(1011, 'WebSocket error'));

    if (url.pathname === '/tcp-v2') server.send(new Uint8Array([0x56, flow ? 0x03 : 0x02, 0x00, 0x00]));

    ctx.waitUntil((async () => {
      try {
        if (!flow) {
          while (!closed) {
            const { value, done } = await reader.read();
            if (done) break;
            if (server.readyState !== WebSocket.OPEN) return;
            if (value.byteLength > 65536) {
              for (let offset = 0; offset < value.byteLength && !closed; offset += 65536) {
                if (server.readyState !== WebSocket.OPEN) return;
                server.send(value.subarray(offset, Math.min(offset + 65536, value.byteLength)));
              }
            } else {
              server.send(value);
            }
          }
        } else {
          while (!closed) {
            while (flow && sentBytes - ackedBytes >= downlinkWindow && !closed) {
              await new Promise(resolve => { resume = resolve; });
            }
            if (closed) break;
            const { value, done } = await reader.read();
            if (done) break;
            for (let offset = 0; offset < value.byteLength && !closed;) {
              while (flow && sentBytes - ackedBytes >= downlinkWindow && !closed) {
                await new Promise(resolve => { resume = resolve; });
              }
              if (server.readyState !== WebSocket.OPEN) return;
              const size = Math.min(value.byteLength - offset, downlinkChunk,
                flow ? downlinkWindow - (sentBytes - ackedBytes) : Infinity);
              server.send(value.subarray(offset, offset + size));
              offset += size;
              if (flow) sentBytes += size;
            }
          }
        }
      } catch (_) {
        cleanup(1011, 'TCP relay failed');
      } finally {
        cleanup();
      }
    })());

    return new Response(null, { status: 101, webSocket: client });
  }
};
'@

# ── Функция создания и деплоя воркера ────────────────────────────────────────

function Deploy-Worker([string]$WorkerName) {
    if (-not $WorkerName) {
        $chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $bytes = New-Object byte[] 6
        $rng.GetBytes($bytes)
        $WorkerName = "mtg-relay-" + (-join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] }))
    } else {
        $WorkerName = Normalize-WorkerName $WorkerName
    }

    Write-Host "`n  [*] Имя воркера: " -NoNewline -ForegroundColor Gray
    Write-Host "$WorkerName" -ForegroundColor Cyan

    if (-not (Confirm-ActionOrEscape "  Готовность к публикации узла в Cloudflare:")) {
        return $null
    }

    $tempDir = [System.IO.Path]::Combine([System.IO.Path]::GetTempPath(), "mirrly-deploy-" + [System.Guid]::NewGuid().ToString("N"))
    $null = New-Item -ItemType Directory -Path $tempDir -Force

    $workerJsPath     = Join-Path $tempDir "worker.js"
    $wranglerTomlPath = Join-Path $tempDir "wrangler.toml"

    [System.IO.File]::WriteAllText($workerJsPath, $WorkerJsCode, [System.Text.UTF8Encoding]::new($false))

    $tomlContent = @"
name = "$WorkerName"
main = "worker.js"
compatibility_date = "2026-09-29"
"@
    [System.IO.File]::WriteAllText($wranglerTomlPath, $tomlContent, [System.Text.UTF8Encoding]::new($false))

    Push-Location $tempDir
    $deploySuccess = $false
    $domain = ""
    $fullOutputText = ""

    try {
        Write-Host "  [1/2] Проверка авторизации Cloudflare..." -ForegroundColor Yellow
        $whoami = Invoke-Wrangler whoami
        $isAuthed = $whoami | Select-String -Pattern "You are logged in" -Quiet
        if (-not $isAuthed) {
            Write-Host "  [!] Не авторизован. Открывается браузер для входа в Cloudflare..." -ForegroundColor Yellow
            Invoke-Wrangler login
            Refresh-CloudflareAccount
        } else {
            $accountLine = ($whoami | Select-String "Account Name|Account ID" | Select-Object -First 1)
            if ($accountLine) {
                $global:CachedCfAccount = $accountLine.ToString().Trim()
                Write-Host "  [OK] $($global:CachedCfAccount)" -ForegroundColor Green
            } else {
                Write-Host "  [OK] Авторизован в Cloudflare" -ForegroundColor Green
            }
        }

        Write-Host "`n  [2/2] Публикую воркер в Cloudflare...`n" -ForegroundColor Cyan

        $deployOutput = Invoke-Wrangler deploy
        $deploySuccess = ($LASTEXITCODE -eq 0)

        $deployOutput | ForEach-Object { 
            Write-Host "  $_"
            $fullOutputText += "$_`n"
        }

        if ($deploySuccess) {
            $urlMatch = $deployOutput | Select-String -Pattern 'https://([a-zA-Z0-9.-]+.workers.dev)' | Select-Object -First 1
            if ($urlMatch) {
                $domain = $urlMatch.Matches[0].Groups[1].Value
            }
        }

    } catch {
        Write-Host "`n  [X] Ошибка во время деплоя: $_" -ForegroundColor Red
        $fullOutputText += "$_`n"
    } finally {
        Pop-Location
        Remove-Item $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    }

    if (-not $deploySuccess) {
        Format-CloudflareError $fullOutputText
        Write-Host "  [X] Деплой не завершился успешно.`n" -ForegroundColor Red
        return $null
    }

    Write-Host ""
    Write-Host "  ╔══════════════════════════════════════════════════════════════════╗" -ForegroundColor Green
    Write-Host "  ║                 Воркер успешно задеплоен!                        ║" -ForegroundColor Green
    Write-Host "  ╚══════════════════════════════════════════════════════════════════╝" -ForegroundColor Green
    Write-Host ""

    if ($domain) {
        $deepLink = "mirrly://worker?name=$([Uri]::EscapeDataString($WorkerName))&domain=$domain"

        Write-Host "  Домен воркера: " -NoNewline -ForegroundColor Gray
        Write-Host "$domain" -ForegroundColor White
        Write-Host "  App Ссылка:    " -NoNewline -ForegroundColor Gray
        Write-Host "$deepLink" -ForegroundColor DarkCyan
        Write-Host ""

        # Выводим QR-код прямо в окно консоли
        Show-QrCode $deepLink

        # Копируем в буфер
        try {
            Set-Clipboard $domain
            Write-Host "  [OK] Домен автоматически скопирован в буфер обмена!" -ForegroundColor Green
        } catch {}

        # Сохраняем в файл истории
        $dateStr = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
        $logLine = "$dateStr | Name: $WorkerName | Domain: $domain | Link: $deepLink"
        Add-Content -Path $HistoryFile -Value $logLine -Encoding UTF8 -ErrorAction SilentlyContinue
        Write-Host "  [OK] Запись сохранена в: $HistoryFile" -ForegroundColor DarkGray
    } else {
        Write-Host "  Воркер '$WorkerName' опубликован!" -ForegroundColor Green
        Write-Host "  (Скопируйте публичный URL из Cloudflare Dashboard)`n" -ForegroundColor Yellow
    }

    return $domain
}

# ── Проверка доступности (Health Check / Ping) ───────────────────────────────

function Test-WorkersHealth {
    Show-Banner
    Write-Host "  Проверка доступности воркеров из истории ($HistoryFile):" -ForegroundColor Cyan
    Write-Host "  ──────────────────────────────────────────────────────────────────" -ForegroundColor DarkGray

    if (-not (Test-Path $HistoryFile)) {
        Write-Host "  (История пуста, нет созданных узлов для проверки)" -ForegroundColor DarkGray
        Write-Host "  ──────────────────────────────────────────────────────────────────`n" -ForegroundColor DarkGray
        return
    }

    $lines = Get-Content $HistoryFile -Encoding UTF8 | Where-Object { $_ -match "Domain:\s*([a-zA-Z0-9.-]+\.workers\.dev)" }
    if (-not $lines -or $lines.Count -eq 0) {
        Write-Host "  (Не найдено доменов воркеров в истории)" -ForegroundColor DarkGray
        Write-Host "  ──────────────────────────────────────────────────────────────────`n" -ForegroundColor DarkGray
        return
    }

    $uniqueDomains = @{}
    foreach ($line in $lines) {
        $match = [System.Text.RegularExpressions.Regex]::Match($line, "Domain:\s*([a-zA-Z0-9.-]+)")
        if ($match.Success) {
            $uniqueDomains[$match.Groups[1].Value] = $true
        }
    }

    $onlineCount = 0
    $totalCount = $uniqueDomains.Keys.Count

    foreach ($domain in $uniqueDomains.Keys) {
        Write-Host "  • $domain ... " -NoNewline -ForegroundColor White
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        try {
            $req = [System.Net.HttpWebRequest]::Create("https://$domain/")
            $req.Timeout = 6000
            $req.Headers.Add("Upgrade", "websocket")
            $req.UserAgent = "Mirrly-HealthCheck/1.0"
            $resp = $req.GetResponse()
            $sw.Stop()
            $code = [int]$resp.StatusCode
            $resp.Close()
            Write-Host "[ONLINE] WSS / HTTP Ready (${sw.ElapsedMilliseconds} ms)" -ForegroundColor Green
            $onlineCount++
        } catch [System.Net.WebException] {
            $sw.Stop()
            if ($_.Response) {
                $code = [int]$_.Response.StatusCode
                if ($code -eq 426 -or $code -eq 400 -or $code -eq 200 -or $code -eq 101) {
                    Write-Host "[ONLINE] WSS Relay Active (Code: $code, ${sw.ElapsedMilliseconds} ms)" -ForegroundColor Green
                    $onlineCount++
                } elseif ($code -eq 403) {
                    Write-Host "[ONLINE/PROTECTED] Relay Active (Code: 403, ${sw.ElapsedMilliseconds} ms)" -ForegroundColor Green
                    $onlineCount++
                } else {
                    Write-Host "[BLOCKED / ERROR: $code] (${sw.ElapsedMilliseconds} ms)" -ForegroundColor Yellow
                }
            } else {
                Write-Host "[UNREACHABLE] Таймаут / узел недоступен" -ForegroundColor Red
            }
        } catch {
            Write-Host "[ERROR] $_" -ForegroundColor Red
        }
    }

    Write-Host "  ──────────────────────────────────────────────────────────────────" -ForegroundColor DarkGray
    Write-Host "  Итог проверки: " -NoNewline -ForegroundColor DarkGray
    if ($onlineCount -eq $totalCount) {
        Write-Host "$onlineCount из $totalCount узлов активны и готовы к работе." -ForegroundColor Green
    } else {
        Write-Host "$onlineCount из $totalCount узлов доступны." -ForegroundColor Yellow
    }
    Write-Host ""
}

# ── Удаление воркера из Cloudflare ───────────────────────────────────────────

function Remove-CloudflareWorker {
    Show-Banner
    Write-Host "  Удаление воркера из Cloudflare:" -ForegroundColor Yellow
    Write-Host "  ──────────────────────────────────────────────────────────────────" -ForegroundColor DarkGray

    $wName = Read-LineOrEscape "  Введите имя воркера для удаления (например: mtg-relay-abc123)"
    if ([string]::IsNullOrWhiteSpace($wName)) { return }
    $wName = Normalize-WorkerName $wName

    if (-not (Confirm-ActionOrEscape "  Вы действительно хотите удалить '$wName' из Cloudflare?")) {
        return
    }

    Write-Host "`n  [*] Отправка запроса на удаление '$wName' в Cloudflare..." -ForegroundColor Cyan
    try {
        $delOutput = Invoke-Wrangler delete $wName --force
        $delOutput | ForEach-Object { Write-Host "  $_" }
        Write-Host "`n  [OK] Операция завершена." -ForegroundColor Green
    } catch {
        Write-Host "  [X] Ошибка удаления: $_" -ForegroundColor Red
    }
}

# ── Функция смены аккаунта Cloudflare ─────────────────────────────────────────

function Switch-CloudflareAccount {
    Write-Host "`n  [*] Сброс текущей авторизации Cloudflare..." -ForegroundColor Yellow
    try {
        Invoke-Wrangler logout
        $global:CachedCfAccount = "Не авторизован"
        Write-Host "  [OK] Сессия Cloudflare сброшена." -ForegroundColor Green
        Write-Host "  При следующем деплое откроется окно для входа в новый аккаунт.`n" -ForegroundColor DarkGray
    } catch {
        Write-Host "  [!] Ошибка сброса: $_" -ForegroundColor Red
    }
}

# ── Функция просмотра сохраненных воркеров ───────────────────────────────────

function Show-SavedWorkers {
    Show-Banner
    Write-Host "  Ваши созданные воркеры ($HistoryFile):" -ForegroundColor Cyan
    Write-Host "  ──────────────────────────────────────────────────────────────────" -ForegroundColor DarkGray

    if (Test-Path $HistoryFile) {
        $rawLines = Get-Content $HistoryFile -Encoding UTF8 | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
        if ($rawLines.Count -gt 0) {
            $idx = 1
            foreach ($line in $rawLines) {
                Write-Host "  [$idx] $line" -ForegroundColor White
                $idx++
            }
            Write-Host "  ──────────────────────────────────────────────────────────────────" -ForegroundColor DarkGray
            Write-Host "  [1-$($rawLines.Count)] Показать QR-код для воркера" -ForegroundColor Yellow
            Write-Host "  [N]   Открыть историю в Блокноте (Notepad)" -ForegroundColor Cyan
            Write-Host "  [Esc] Назад в главное меню" -ForegroundColor DarkGray
            Write-Host ""
            $sel = Read-LineOrEscape "  Выберите действие" ""
            if ($sel -match '^\d+$') {
                $num = [int]$sel
                if ($num -ge 1 -and $num -le $rawLines.Count) {
                    $selectedLine = $rawLines[$num - 1]
                    $matchLink = [System.Text.RegularExpressions.Regex]::Match($selectedLine, "Link:\s*(mirrly://[^\s|]+)")
                    $linkToQr = if ($matchLink.Success) { $matchLink.Groups[1].Value } else {
                        $matchDom = [System.Text.RegularExpressions.Regex]::Match($selectedLine, "Domain:\s*([^\s|]+)")
                        if ($matchDom.Success) { "mirrly://worker?domain=" + $matchDom.Groups[1].Value } else { $null }
                    }
                    if ($linkToQr) {
                        Write-Host "`n  QR-код для узла:" -ForegroundColor Green
                        Show-QrCode $linkToQr
                        Wait-ReturnToMenu
                    }
                }
            } elseif ($sel -eq "N" -or $sel -eq "n") {
                Start-Process "notepad.exe" $HistoryFile
            }
            return
        } else {
            Write-Host "  (Список пуст)" -ForegroundColor DarkGray
        }
    } else {
        Write-Host "  (Вы еще не создавали воркеры)" -ForegroundColor DarkGray
    }
    Write-Host "  ──────────────────────────────────────────────────────────────────`n" -ForegroundColor DarkGray
}

# ── Главный интерактивный цикл ───────────────────────────────────────────────

Check-NodeJs

:mainLoop while ($true) {
    Show-Banner
    Write-Host "  Выберите действие (или нажмите Esc для выхода):" -ForegroundColor Yellow
    Write-Host "  [1] Создать новый воркер (авто-имя, 1 клик)" -ForegroundColor White
    Write-Host "  [2] Создать воркер с моим именем" -ForegroundColor White
    Write-Host "  [3] Проверить доступность и пинг воркеров (Health Check)" -ForegroundColor White
    Write-Host "  [4] Просмотреть список и QR-коды моих воркеров" -ForegroundColor White
    Write-Host "  [5] Открыть файл истории в Блокноте" -ForegroundColor White
    Write-Host "  [6] Удалить воркер из Cloudflare" -ForegroundColor White
    Write-Host "  [7] Сменить аккаунт Cloudflare (войти под другой почтой)" -ForegroundColor White
    Write-Host "  [0] Выход (Esc)" -ForegroundColor DarkGray
    Write-Host ""

    $choice = Read-LineOrEscape "  Ваш выбор (0-7)" ""

    if ($null -eq $choice) {
        Write-Host "`n  До свидания!`n" -ForegroundColor Cyan
        break mainLoop
    }

    switch ($choice.Trim()) {
        "1" {
            $domain = Deploy-Worker ""
            Wait-ReturnToMenu
        }
        "2" {
            $rawInput = Read-LineOrEscape "  Введите желаемое имя воркера (например: My Proxy Worker!)"
            if (-not [string]::IsNullOrWhiteSpace($rawInput)) {
                $customName = Normalize-WorkerName $rawInput
                if ($customName -ne $rawInput.Trim().ToLower()) {
                    Write-Host "  [*] Имя нормализовано для Cloudflare: " -NoNewline -ForegroundColor Gray
                    Write-Host "$customName" -ForegroundColor Yellow
                }
                $domain = Deploy-Worker $customName
            }
            Wait-ReturnToMenu
        }
        "3" {
            Test-WorkersHealth
            Wait-ReturnToMenu
        }
        "4" {
            Show-SavedWorkers
            Wait-ReturnToMenu
        }
        "5" {
            if (-not (Test-Path $HistoryFile)) {
                New-Item -ItemType File -Path $HistoryFile -Force | Out-Null
            }
            Start-Process "notepad.exe" $HistoryFile
        }
        "6" {
            Remove-CloudflareWorker
            Wait-ReturnToMenu
        }
        "7" {
            Switch-CloudflareAccount
            Wait-ReturnToMenu
        }
        "0" {
            Write-Host "`n  До свидания!`n" -ForegroundColor Cyan
            break mainLoop
        }
        default {
            Write-Host "  [!] Некорректный выбор. Повторите ввод." -ForegroundColor DarkYellow
            Start-Sleep -Milliseconds 800
        }
    }
}
