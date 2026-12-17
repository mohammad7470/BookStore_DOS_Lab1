# ==========================================
# Bazar.com - Lab 2 demo client
# ==========================================
# Sends requests to the Frontend and to the replicas, prints the results in a
# readable format, and shows the Lab 2 features:
#   - the three new books
#   - the frontend cache (MISS, then HIT) and its invalidation after a write
#   - primary-backup replication (both catalog replicas return the same data)
#   - round-robin load balancing (visible in the saved logs)
# Saves:
#   docs\output-lab2.txt   what the client printed
#   docs\logs-lab2.txt     what all the services logged during this run
#
# Run from the project root (Docker Compose must be up):
#   docker compose up --build -d
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\demo-lab2.ps1

$frontend = "http://localhost:8080"
$catalog1 = "http://localhost:8081"   # catalog primary
$catalog2 = "http://localhost:8083"   # catalog backup

$projectRoot = Split-Path -Parent $PSScriptRoot
$docsDir = Join-Path $projectRoot "docs"
$outFile = Join-Path $docsDir "output-lab2.txt"
$logFile = Join-Path $docsDir "logs-lab2.txt"

New-Item -ItemType Directory -Force -Path $docsDir | Out-Null

# Start a fresh output file
Set-Content -Path $outFile -Value "Bazar.com - Lab 2 client output" -Encoding UTF8

# Remember when this run started, to keep only its log lines later
$runStart = (Get-Date).ToUniversalTime().AddSeconds(-5).ToString("yyyy-MM-ddTHH:mm:ssZ")

# Print a line on the screen and also append it to the output file
function Say([string]$text = "") {
    Write-Host $text
    Add-Content -Path $outFile -Value $text -Encoding UTF8
}

# Print an HTTP error (status code and the JSON error returned by the server)
function Show-Error($err) {
    $code = ""
    if ($err.Exception.Response) {
        $code = [int]$err.Exception.Response.StatusCode
    }
    $body = ""
    if ($err.ErrorDetails -and $err.ErrorDetails.Message) {
        $body = $err.ErrorDetails.Message
    }
    elseif ($err.Exception.Response) {
        # Windows PowerShell 5.1: read the error body from the response stream
        try {
            $stream = $err.Exception.Response.GetResponseStream()
            if ($stream.CanSeek) { $stream.Position = 0 }
            $reader = New-Object System.IO.StreamReader($stream)
            $body = $reader.ReadToEnd()
            $reader.Close()
        }
        catch { }
    }
    if (-not $body) {
        $body = $err.Exception.Message
    }
    Say "   ERROR (HTTP $code): $body"
}

function Show-Search([string]$topic) {
    Say ">> search('$topic')    GET /search/$topic"
    try {
        $encoded = [uri]::EscapeDataString($topic)
        $response = Invoke-RestMethod -Uri "$frontend/search/$encoded"
        # Go through the result one element at a time (it is a JSON array)
        $books = @()
        foreach ($item in @($response)) {
            if ($item -ne $null) { $books += $item }
        }
        if ($books.Count -eq 0) {
            Say "   (no books found)"
        }
        else {
            foreach ($b in $books) {
                Say ("   [{0}] {1}" -f $b.id, $b.title)
            }
        }
    }
    catch {
        Show-Error $_
    }
    Say
}

function Show-Info([int]$id) {
    Say ">> info($id)    GET /info/$id"
    try {
        $b = Invoke-RestMethod -Uri "$frontend/info/$id"
        Say ("   Title    : {0}" -f $b.title)
        Say ("   Topic    : {0}" -f $b.topic)
        Say ("   Price    : {0}" -f $b.price)
        Say ("   In stock : {0}" -f $b.quantity)
    }
    catch {
        Show-Error $_
    }
    Say
}

function Do-Purchase([int]$id) {
    Say ">> purchase($id)    POST /purchase/$id"
    try {
        $r = Invoke-RestMethod -Method Post -Uri "$frontend/purchase/$id"
        Say ("   {0}" -f $r.message)
    }
    catch {
        Show-Error $_
    }
    Say
}

# info through the Frontend, showing whether the cache answered (X-Cache header)
function Show-InfoCache([int]$id) {
    try {
        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $resp = Invoke-WebRequest -UseBasicParsing -Uri "$frontend/info/$id"
        $sw.Stop()
        $b = $resp.Content | ConvertFrom-Json
        $label = $resp.Headers["X-Cache"]
        Say (">> info({0})    cache {1,-4}  {2,7:N1} ms   stock = {3}, price = {4}" -f $id, $label, $sw.Elapsed.TotalMilliseconds, $b.quantity, $b.price)
    }
    catch {
        Show-Error $_
    }
}

# info read directly from one catalog replica (no frontend, no cache)
function Show-Replica([string]$name, [string]$url, [int]$id) {
    try {
        $b = Invoke-RestMethod -Uri "$url/info/$id"
        Say ("   {0,-20} stock = {1}, price = {2}" -f $name, $b.quantity, $b.price)
    }
    catch {
        Show-Error $_
    }
}

# Make sure the system is up before starting
try {
    Invoke-RestMethod -Uri "$frontend/info/1" | Out-Null
}
catch {
    Write-Host "Frontend is not reachable at $frontend."
    Write-Host "Start the system first:  docker compose up --build -d"
    exit 1
}

Say ("Run at: {0}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"))
Say "Frontend: $frontend"
Say

Say "=== 1. Search by topic (includes the three new books) ==="
Say
Show-Search "distributed systems"
Show-Search "undergraduate school"

Say "=== 2. Info about the new books ==="
Say
Show-Info 5
Show-Info 6
Show-Info 7

Say "=== 3. Cache: the first read is a MISS, the next ones are HITs ==="
Say
# A write on book 3 invalidates it, so the demo starts with a cold entry
$null = Invoke-RestMethod -Method Put -Uri "$catalog1/update/stock/3?change=0"
Show-InfoCache 3
Show-InfoCache 3
Show-InfoCache 3
Say

Say "=== 4. Cache consistency: a purchase invalidates the cached book ==="
Say
Show-InfoCache 3
Do-Purchase 3
Say "Next read after the purchase (the catalog removed book 3 from the cache):"
Show-InfoCache 3
Show-InfoCache 3
Say

Say "=== 5. Replication: both catalog replicas hold the same data ==="
Say
Say "Book 3 read directly from each replica after the purchase:"
Show-Replica "catalog 1 (primary)" $catalog1 3
Show-Replica "catalog 2 (backup)" $catalog2 3
Say
Say "Price update sent to the BACKUP (it forwards the write to the primary):"
try {
    $r = Invoke-RestMethod -Method Put -Uri "$catalog2/update/price/3?price=80"
    Say ("   {0}" -f $r.message)
}
catch {
    Show-Error $_
}
Show-Replica "catalog 1 (primary)" $catalog1 3
Show-Replica "catalog 2 (backup)" $catalog2 3
Show-InfoCache 3
Say
# Put the original price back
$null = Invoke-RestMethod -Method Put -Uri "$catalog1/update/price/3?price=75"

Say "=== 6. Load balancing: four searches through the Frontend ==="
Say
for ($i = 1; $i -le 4; $i++) {
    $null = Invoke-RestMethod -Uri "$frontend/search/distributed%20systems"
}
Say "   Sent 4 searches. docs\logs-lab2.txt shows them alternating between"
Say "   http://catalog:8081 and http://catalog2:8081 ([Frontend] -> catalog lines)."
Say

Say "=== Done ==="

# Save the logs written by all the services during this run
Start-Sleep -Seconds 1
Push-Location $projectRoot
docker compose logs --no-color --since $runStart | Out-File -FilePath $logFile -Encoding utf8
Pop-Location

Write-Host ""
Write-Host "Saved: docs\output-lab2.txt"
Write-Host "Saved: docs\logs-lab2.txt"
