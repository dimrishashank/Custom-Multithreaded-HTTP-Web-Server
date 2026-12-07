$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path out | Out-Null

$sources = Get-ChildItem -Path src, tests, benchmarks -Recurse -Filter *.java | ForEach-Object { $_.FullName }
javac --release 17 -d out $sources
Write-Host "Compiled $($sources.Count) Java source files into ./out"
