# Run against the local release profile. Appends a publish and a rollback to history.
$ErrorActionPreference = 'Stop'
$api = 'http://127.0.0.1:18881/console/api'
function Assert-Gateways($release) {
    $deadline = (Get-Date).AddSeconds(20)
    do {
        $correct = 0
        foreach ($port in 18880,18882) {
            $response = Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:$port/api/orders"
            $body = $response.Content | ConvertFrom-Json
            if ($body.service -eq $release.destination -and
                [long](@($response.Headers['X-Route-Revision'])[0]) -eq $release.revision) { $correct++ }
        }
        if ($correct -eq 2) { return }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    throw "Gateways did not converge on release $($release.revision)"
}
$before = Invoke-RestMethod "$api/current"
$next = if ($before.destination -eq 'orders-v1') { 'orders-v2' } else { 'orders-v1' }
$csrf = Invoke-RestMethod "$api/csrf" -SessionVariable session
$headers = @{'X-CSRF-TOKEN' = $csrf}
$change = @{expectedRevision=$before.revision; destination=$next} | ConvertTo-Json
$published = Invoke-RestMethod "$api/releases" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $change
Assert-Gateways $published
$rollback = @{expectedRevision=$published.revision} | ConvertTo-Json
$restored = Invoke-RestMethod "$api/rollback" -Method Post -WebSession $session -Headers $headers -ContentType 'application/json' -Body $rollback
if ($restored.destination -ne $before.destination) { throw 'Rollback restored the wrong destination' }
Assert-Gateways $restored
Write-Host "Both gateways served $next at r$($published.revision), then $($restored.destination) at r$($restored.revision)."
