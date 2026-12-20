# ==========================================
# Bazar.com - Lab 2 measurements
# ==========================================
# Measures, from the client machine:
#   1. Average response time of info (query) and purchase requests,
#      with the frontend cache ON and OFF.
#   2. Cost of the cache consistency operations: latency of a catalog write
#      with invalidation ON and OFF.
#   3. Latency of a request that sees a cache miss (right after an
#      invalidation) compared with a request that is a cache hit.
#
# The script switches CACHE_ENABLED and INVALIDATE_ENABLED by itself
# (it re-creates the frontend / catalog containers with docker compose),
# and puts everything back to normal at the end.
#
# Results: printed as a table, and saved to
#   docs\measurements-lab2.csv   (one row per measurement)
#   docs\measurements-lab2.txt   (the same table as text)
#
# Run from the project root (the system must be built and running):
#   docker compose up --build -d
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\measure-lab2.ps1
# Optional: number of repetitions per measurement (default 50)
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\measure-lab2.ps1 -N 100

param(
    [int]$N = 50
)

$frontend = "http://localhost:8080"
$catalogPrimary = "http://localhost:8081"
$bookId = 5          # book used for all measurements
$price = 40          # its price (writes set the same price again)

$projectRoot = Split-Path -Parent $PSScriptRoot
$docsDir = Join-Path $projectRoot "docs"
$csvFile = Join-Path $docsDir "measurements-lab2.csv"
$txtFile = Join-Path $docsDir "measurements-lab2.txt"
New-Item -ItemType Directory -Force -Path $docsDir | Out-Null

Add-Type -AssemblyName System.Net.Http
$client = New-Object System.Net.Http.HttpClient
$client.Timeout = [TimeSpan]::FromSeconds(30)

$results = @()

# ---------- helpers ----------

# Sends one request and returns @{ Ms = time in ms; Status = code; Cache = X-Cache header }
function Send-Request([string]$method, [string]$url) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    if ($method -eq "GET") {
        $resp = $client.GetAsync($url).Result
    }
    elseif ($method -eq "PUT") {
        $resp = $client.PutAsync($url, (New-Object System.Net.Http.StringContent(""))).Result
    }
    else {
        $resp = $client.PostAsync($url, (New-Object System.Net.Http.StringContent(""))).Result
    }
    $null = $resp.Content.ReadAsStringAsync().Result
    $sw.Stop()

    $cache = ""
    $values = $null
    if ($resp.Headers.TryGetValues("X-Cache", [ref]$values)) {
        $cache = ($values | Select-Object -First 1)
    }
    return @{ Ms = $sw.Elapsed.TotalMilliseconds; Status = [int]$resp.StatusCode; Cache = $cache }
}

# Adds one measurement (a list of times in ms) to the results
function Add-Result([string]$experiment, [string]$request, [string]$mode, $times, [int]$errors) {
    $stats = $times | Measure-Object -Average -Minimum -Maximum
    $script:results += [pscustomobject]@{
        Experiment = $experiment
        Request    = $request
        Mode       = $mode
        N          = $stats.Count
        AvgMs      = [math]::Round($stats.Average, 2)
        MinMs      = [math]::Round($stats.Minimum, 2)
        MaxMs      = [math]::Round($stats.Maximum, 2)
        Errors     = $errors
    }
    Write-Host ("   {0,-10} {1,-14} avg {2,8:N2} ms   (n={3}, errors={4})" -f $request, $mode, $stats.Average, $stats.Count, $errors)
}

# Waits until a URL answers HTTP 200 (after a container was re-created)
function Wait-Ready([string]$url) {
    for ($i = 0; $i -lt 60; $i++) {
        try {
            if ((Send-Request "GET" $url).Status -eq 200) { return }
        }
        catch { }
        Start-Sleep -Seconds 1
    }
    throw "Service at $url did not become ready"
}

# Re-creates a service with the given environment value, and waits for it
function Restart-With([string]$service, [string]$name, [string]$value) {
    Write-Host ""
    Write-Host ">> Restarting '$service' with $name=$value ..."
    Set-Item -Path "env:$name" -Value $value
    Push-Location $projectRoot
    docker compose up -d $service 2>&1 | Out-Null
    Pop-Location
    Wait-Ready "$frontend/info/$bookId"
    Wait-Ready "$catalogPrimary/info/$bookId"
    Start-Sleep -Seconds 2
}

# ---------- check the system ----------

try {
    Wait-Ready "$frontend/info/$bookId"
}
catch {
    Write-Host "The system is not reachable. Start it first:  docker compose up --build -d"
    exit 1
}

Write-Host "Bazar.com - Lab 2 measurements  (N = $N repetitions per measurement)"

# Enough stock for all the purchases of this run
$null = Send-Request "PUT" "$catalogPrimary/update/stock/$bookId`?change=$(2 * $N + 10)"

# ---------- 1. cache OFF vs ON ----------

foreach ($mode in @("false", "true")) {

    Restart-With "frontend" "CACHE_ENABLED" $mode
    $label = if ($mode -eq "true") { "cache ON" } else { "cache OFF" }

    # One warm-up request (fills the cache when it is on)
    $null = Send-Request "GET" "$frontend/info/$bookId"

    $times = @(); $errors = 0
    for ($i = 0; $i -lt $N; $i++) {
        $r = Send-Request "GET" "$frontend/info/$bookId"
        if ($r.Status -ne 200) { $errors++ } else { $times += $r.Ms }
    }
    Add-Result "1. Response time" "info" $label $times $errors

    $times = @(); $errors = 0
    for ($i = 0; $i -lt $N; $i++) {
        $r = Send-Request "POST" "$frontend/purchase/$bookId"
        if ($r.Status -ne 200) { $errors++ } else { $times += $r.Ms }
    }
    Add-Result "1. Response time" "purchase" $label $times $errors
}

# ---------- 2. cost of invalidation (catalog writes) ----------

foreach ($mode in @("false", "true")) {

    Restart-With "catalog" "INVALIDATE_ENABLED" $mode
    $label = if ($mode -eq "true") { "invalidate ON" } else { "invalidate OFF" }

    $times = @(); $errors = 0
    for ($i = 0; $i -lt $N; $i++) {
        $r = Send-Request "PUT" "$catalogPrimary/update/price/$bookId`?price=$price"
        if ($r.Status -ne 200) { $errors++ } else { $times += $r.Ms }
    }
    Add-Result "2. Write latency" "update" $label $times $errors
}

# ---------- 3. cache miss vs cache hit ----------

$missTimes = @(); $hitTimes = @(); $errors = 0
for ($i = 0; $i -lt $N; $i++) {

    # A write: the primary catalog invalidates the book in the cache
    $null = Send-Request "PUT" "$catalogPrimary/update/price/$bookId`?price=$price"

    # First read after the invalidation: must be a miss
    $r = Send-Request "GET" "$frontend/info/$bookId"
    if ($r.Status -eq 200 -and $r.Cache -eq "MISS") { $missTimes += $r.Ms } else { $errors++ }

    # Second read: must be a hit
    $r = Send-Request "GET" "$frontend/info/$bookId"
    if ($r.Status -eq 200 -and $r.Cache -eq "HIT") { $hitTimes += $r.Ms } else { $errors++ }
}
Write-Host ""
Add-Result "3. After invalidation" "info" "cache MISS" $missTimes 0
Add-Result "3. After invalidation" "info" "cache HIT" $hitTimes 0
if ($errors -gt 0) {
    Write-Host "   ($errors reads did not have the expected MISS/HIT label)"
}

# ---------- put everything back ----------

Remove-Item env:CACHE_ENABLED -ErrorAction SilentlyContinue
Remove-Item env:INVALIDATE_ENABLED -ErrorAction SilentlyContinue
Push-Location $projectRoot
docker compose up -d 2>&1 | Out-Null
Pop-Location

# ---------- results ----------

$table = $results | Format-Table Experiment, Request, Mode, N, AvgMs, MinMs, MaxMs, Errors -AutoSize | Out-String

Write-Host ""
Write-Host "=== Results (times in milliseconds) ==="
Write-Host $table

$results | Export-Csv -Path $csvFile -NoTypeInformation -Encoding UTF8
Set-Content -Path $txtFile -Value ("Bazar.com - Lab 2 measurements, N = $N, " + (Get-Date -Format "yyyy-MM-dd HH:mm") + "`r`n" + $table) -Encoding UTF8

Write-Host "Saved: docs\measurements-lab2.csv"
Write-Host "Saved: docs\measurements-lab2.txt"
