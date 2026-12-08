[CmdletBinding()]
param([switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { (Get-Command java).Source }
$run = Join-Path $repo '.gatekeeper'
New-Item -ItemType Directory -Force $run | Out-Null
if (-not $SkipBuild) {
    foreach ($module in 'api-management-service','smart-gateway-service') {
        & mvn -q -f (Join-Path $repo "$module/pom.xml") package
        if ($LASTEXITCODE) { throw "Build failed for $module" }
    }
}
# Check all ports before starting so an existing service cannot be mistaken for this stack.
foreach ($port in 18880,18881,18882,18901,18902) {
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $port)
    try { $listener.Start() } finally { $listener.Stop() }
}
$children = @()
function Start-ServiceProcess($name, $arguments) {
    Start-Process -FilePath $java -ArgumentList $arguments -WindowStyle Hidden -PassThru -WorkingDirectory $repo `
        -RedirectStandardOutput (Join-Path $run "$name.log") -RedirectStandardError (Join-Path $run "$name.err")
}
try {
    $children += Start-ServiceProcess 'orders' 'demo/OrdersServices.java'
    $management = 'api-management-service/target/api-management-service-0.0.1-SNAPSHOT.jar'
    $gateway = 'smart-gateway-service/target/smart-gateway-service-0.0.1-SNAPSHOT.jar'
    $children += Start-ServiceProcess 'management' "-Xmx256m -jar $management --spring.profiles.active=releases"
    foreach ($port in 18880,18882) {
        $children += Start-ServiceProcess "gateway-$port" "-Xmx192m -jar $gateway --spring.profiles.active=releases --server.port=$port"
    }
    Write-Host 'Release console: http://127.0.0.1:18881/console/index.html'
    Write-Host 'Press Ctrl+C to stop. Startup logs and release data are in .gatekeeper/.'
    while ($true) {
        foreach ($child in $children) {
            if ($child.HasExited) { throw "Process $($child.Id) stopped. See .gatekeeper logs." }
        }
        Start-Sleep -Seconds 1
    }
} finally {
    foreach ($child in $children) {
        if (-not $child.HasExited) { $child.Kill(); $child.WaitForExit() }
    }
}
