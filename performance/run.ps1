param(
 [Parameter(Mandatory)][string]$Results,
 [string]$K6='k6',
 [switch]$Soak,
 [switch]$Burst
)
$ErrorActionPreference='Stop'
$null=New-Item -ItemType Directory -Path $Results -Force
$o=(Resolve-Path -LiteralPath $Results).Path
$env:K6_NO_USAGE_REPORT='true'
function Start-Stage([string]$mode,[int]$rate,[int]$seconds,[string]$name){
 $env:MODE=$mode
 $env:RPS="$rate"
 $env:SECONDS_PER_STAGE="$seconds"
 $env:RESULT="$o/$name.json"
 if(Test-Path -LiteralPath $env:RESULT){throw 'Use a fresh results directory'}
 $name | Set-Content -Encoding ascii "$o/current.txt"
 & $K6 run -q "$PSScriptRoot/load.js"
 if($LASTEXITCODE -ne 0){throw 'Load generator failed'}
 $script:report=Get-Content $env:RESULT | ConvertFrom-Json
 if(!$script:report.total){throw 'No HTTP attempts'}
}
 $probe=Invoke-WebRequest http://127.0.0.1:18301/edge-tools/bench -TimeoutSec 5
 if(!$probe.Headers['X-GateKeeper-Request-Id'] -or ($probe.Content|ConvertFrom-Json).release -ne 'blue'){throw 'Check the benchmark route'}
try{
 if($Soak){Start-Stage forward 200 1800 '19-soak-200';return}
 if($Burst){Start-Stage burst 0 1 '15-burst-500';return}
 Start-Stage direct 1000 12 '01-direct'
 $step=2
 foreach($rate in 50,100,200,250,300,350,400,600,800,1000,1250,1500,2000){
   Start-Stage forward $rate 30 ('{0:00}-forward-{1}' -f $step,$rate)
   $step++
   if(($report.dropped+$report.errors) -gt .02*$report.total -or $report.latency.'p(95)' -gt 50){
     Write-Warning 'Stopping the ramp at the first overloaded stage'
     break
   }
 }
 Start-Stage cache 300 30 '16-cache-300'
}finally{
 'Idle'|Set-Content -Encoding ascii "$o/current.txt"
}
