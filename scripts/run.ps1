param(
    [string]$Mode = "threadpool",
    [int]$Port = 8080,
    [string]$Cache = "true"
)
$ErrorActionPreference = "Stop"
& "$PSScriptRoot\build.ps1"
java -cp out com.shashank.httpserver.Main --mode=$Mode --port=$Port --cache=$Cache
