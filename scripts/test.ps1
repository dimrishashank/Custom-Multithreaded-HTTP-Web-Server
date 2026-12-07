$ErrorActionPreference = "Stop"
& "$PSScriptRoot\build.ps1"
java -cp out com.shashank.httpserver.HttpServerTestSuite
