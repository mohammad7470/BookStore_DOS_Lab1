# ==========================================
# Bazar.com - Lab 1 demo client
# ==========================================
# Sends a series of requests to the Frontend (info, search, purchase),
# prints the results in a readable format, and saves:
#   docs\output-lab1.txt   what the client printed
#   docs\logs-lab1.txt     what the three services logged during this run
#
# Run from the project root (Docker Compose must be up):
#   docker compose up -d
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\demo-lab1.ps1

$frontend = "http://localhost:8080"

$projectRoot = Split-Path -Parent $PSScriptRoot
$docsDir = Join-Path $projectRoot "docs"
$outFile = Join-Path $docsDir "output-lab1.txt"
$logFile = Join-Path $docsDir "logs-lab1.txt"

New-Item -ItemType Directory -Force -Path $docsDir | Out-Null

# Start a fresh output file
Set-Content -Path $outFile -Value "Bazar.com - Lab 1 client output" -Encoding UTF8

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

# Make sure the system is up before starting
try {
    Invoke-RestMethod -Uri "$frontend/info/1" | Out-Null
}
catch {
    Write-Host "Frontend is not reachable at $frontend."
    Write-Host "Start the system first:  docker compose up -d"
    exit 1
}

Say ("Run at: {0}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"))
Say "Frontend: $frontend"
Say

Say "=== 1. Search by topic ==="
Say
Show-Search "distributed systems"
Show-Search "undergraduate school"
Show-Search "databases"

Say "=== 2. Info about a book ==="
Say
Show-Info 1
Show-Info 99

Say "=== 3. Purchase ==="
Say
Say "Stock before the purchase:"
Show-Info 2
Do-Purchase 2
Say "Stock after the purchase:"
Show-Info 2
Say "Purchase of a book that does not exist:"
Do-Purchase 99

Say "=== Done ==="

# Save the logs written by the three services during this run
Start-Sleep -Seconds 1
Push-Location $projectRoot
docker compose logs --no-color --since $runStart | Out-File -FilePath $logFile -Encoding utf8
Pop-Location

Write-Host ""
Write-Host "Saved: docs\output-lab1.txt"
Write-Host "Saved: docs\logs-lab1.txt"
