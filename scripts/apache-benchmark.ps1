param(
    [int]$Requests = 10000,
    [int]$Concurrency = 250
)

$ErrorActionPreference = "Stop"

function Resolve-AbPath {
    $cmd = Get-Command ab.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $pkg = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Filter ab.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($pkg) { return $pkg.FullName }
    throw "Apache Benchmark (ab.exe) not found. Install via: winget install ApacheLounge.httpd"
}

function Start-TestServer([string]$Mode, [int]$Port, [string]$Cache) {
    $proc = Start-Process -FilePath "java" `
        -ArgumentList @("-cp", "out", "com.shashank.httpserver.Main", "--mode=$Mode", "--host=127.0.0.1", "--port=$Port", "--cache=$Cache", "--keep-alive-max=500", "--quiet") `
        -PassThru -WindowStyle Hidden
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Milliseconds 100
        try {
            $client = New-Object System.Net.Sockets.TcpClient
            $client.Connect("127.0.0.1", $Port)
            $client.Close()
            return $proc
        } catch {
            if ($proc.HasExited) {
                throw "Server exited prematurely with code $($proc.ExitCode)"
            }
        }
    }
    Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
    throw "Timed out waiting for server on port $Port"
}

& "$PSScriptRoot\build.ps1"
$ab = Resolve-AbPath
Write-Host "Using Apache Benchmark: $ab"

$tmpJson = [System.IO.Path]::GetTempFileName()
Set-Content -Path $tmpJson -Value '{"bench":"apache-benchmark","author":"Shashank Dimri"}' -NoNewline -Encoding Ascii

try {
    # 1. Primary ThreadPool Server: 10,000-request suites at c=250
    $port = 18080
    $srv = Start-TestServer -Mode "threadpool" -Port $port -Cache "true"
    try {
        Write-Host "`n[Warmup] 500 requests..."
        & $ab -n 500 -c 25 -k "http://127.0.0.1:$port/index.html" | Out-Null

        Write-Host "`n=== 1) Apache Benchmark: Static Cached GET ($Requests reqs, c=$Concurrency, Keep-Alive) ==="
        & $ab -n $Requests -c $Concurrency -k "http://127.0.0.1:$port/index.html"

        Write-Host "`n=== 2) Apache Benchmark: Dynamic Header Routing X-API-Version: 2 ($Requests reqs, c=$Concurrency) ==="
        & $ab -n $Requests -c $Concurrency -k -H "X-API-Version: 2" "http://127.0.0.1:$port/api/info"

        Write-Host "`n=== 3) Apache Benchmark: POST /api/echo JSON ($Requests reqs, c=$Concurrency) ==="
        & $ab -n $Requests -c $Concurrency -k -p $tmpJson -T "application/json" "http://127.0.0.1:$port/api/echo"
    } finally {
        Stop-Process -Id $srv.Id -Force -ErrorAction SilentlyContinue
    }

    # 2. Static Cache Optimization Comparison (Uncached vs Cached + GZIP)
    Write-Host "`n=== 4a) Apache Benchmark: Static Uncached Disk I/O (5000 reqs, c=100, gzip) ==="
    $srvUncached = Start-TestServer -Mode "threadpool" -Port 18081 -Cache "false"
    try {
        & $ab -n 300 -c 20 -k -H "Accept-Encoding: gzip" "http://127.0.0.1:18081/index.html" | Out-Null
        & $ab -n 5000 -c 100 -k -H "Accept-Encoding: gzip" "http://127.0.0.1:18081/index.html"
    } finally {
        Stop-Process -Id $srvUncached.Id -Force -ErrorAction SilentlyContinue
    }

    Write-Host "`n=== 4b) Apache Benchmark: Static In-Memory Pre-GZIP Cache (5000 reqs, c=100, gzip) ==="
    $srvCached = Start-TestServer -Mode "threadpool" -Port 18082 -Cache "true"
    try {
        & $ab -n 300 -c 20 -k -H "Accept-Encoding: gzip" "http://127.0.0.1:18082/index.html" | Out-Null
        & $ab -n 5000 -c 100 -k -H "Accept-Encoding: gzip" "http://127.0.0.1:18082/index.html"
    } finally {
        Stop-Process -Id $srvCached.Id -Force -ErrorAction SilentlyContinue
    }

    # 3. Architecture Comparison: Unbounded Thread-Per-Request vs ThreadPool (non-keepalive connection churn)
    Write-Host "`n=== 5a) Apache Benchmark: Unbounded MultiThreaded Mode (2000 reqs, c=100) ==="
    $srvMt = Start-TestServer -Mode "multithreaded" -Port 18083 -Cache "true"
    try {
        & $ab -n 200 -c 20 "http://127.0.0.1:18083/api/benchmark/work" | Out-Null
        & $ab -n 2000 -c 100 "http://127.0.0.1:18083/api/benchmark/work"
    } finally {
        Stop-Process -Id $srvMt.Id -Force -ErrorAction SilentlyContinue
    }

    Write-Host "`n=== 5b) Apache Benchmark: Bounded ThreadPool Mode (2000 reqs, c=100) ==="
    $srvTp = Start-TestServer -Mode "threadpool" -Port 18084 -Cache "true"
    try {
        & $ab -n 200 -c 20 "http://127.0.0.1:18084/api/benchmark/work" | Out-Null
        & $ab -n 2000 -c 100 "http://127.0.0.1:18084/api/benchmark/work"
    } finally {
        Stop-Process -Id $srvTp.Id -Force -ErrorAction SilentlyContinue
    }
} finally {
    Remove-Item -Path $tmpJson -Force -ErrorAction SilentlyContinue
}
