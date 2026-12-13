# Restore a local GateKeeper backup into a fresh, temporary, loopback-only cluster.
param([string]$Bin='C:\Program Files\PostgreSQL\18\bin')
$ErrorActionPreference='Stop'
if(!$env:PGPASSWORD){throw 'Set PGPASSWORD for the local management database'}
$source=@('-h','127.0.0.1','-p','5432','-U','gatekeeper','-d','gatekeeper_management','-w')
$target=@('-h','127.0.0.1','-p','19405','-U','restore_test','-d','postgres','-w')
$tables=@('organizations','api_routes','management_users','route_configuration_versions','control_plane_audit_records','route_allowed_methods','route_header_rules','roles','tenant_api_keys','revoked_sessions','flyway_schema_history')
$sql=($tables | ForEach-Object {"select '$_',count(*) from $_"}) -join ' union all '
$sql+=' order by 1'
$dir=Join-Path ([System.IO.Path]::GetTempPath()) ('gatekeeper-restore-'+[guid]::NewGuid().ToString('N'))
$null=New-Item -ItemType Directory -Path $dir
$original=$env:PGPASSWORD

function Assert-Success([string]$operation){if($LASTEXITCODE -ne 0){throw "$operation failed"}}
try{
 $before=& "$Bin/psql.exe" @source -XAt -c $sql
 Assert-Success 'Source check'
 & "$Bin/pg_dump.exe" @source -Fc -f "$dir/backup.dump"
 Assert-Success 'Backup'
 $env:PGPASSWORD=[guid]::NewGuid().ToString('N')
 Set-Content -Encoding ascii -Path "$dir/local-password" -Value $env:PGPASSWORD
 & "$Bin/initdb.exe" -D "$dir/data" -U restore_test "--pwfile=$dir/local-password" -A scram-sha-256 -E UTF8 --locale=C | Out-Null
 Assert-Success 'Initialize'
 $ctl=Start-Process -WindowStyle Hidden -FilePath "$Bin/pg_ctl.exe" -ArgumentList "-D `"$dir/data`" -l `"$dir/server.log`" -o `"-h 127.0.0.1 -p 19405`" -w start" -PassThru
 if(!$ctl.WaitForExit(75000) -or $ctl.ExitCode -ne 0){throw 'Failed to start restore sandbox'}

 & "$Bin/pg_restore.exe" @target --single-transaction --no-owner --no-privileges "$dir/backup.dump"
 Assert-Success 'Restore'
 $after=& "$Bin/psql.exe" @target -XAt -c $sql
 Assert-Success 'Target check'
 if(Compare-Object $before $after){throw 'Table counts do not match'}
 $after
 'Verified PostgreSQL backup and isolated restore'
}finally{
 $env:PGPASSWORD=$original
 if(Test-Path -LiteralPath "$dir/data/postmaster.pid"){
   & "$Bin/pg_ctl.exe" -D "$dir/data" -w -m fast stop | Out-Null
   Assert-Success 'Stop sandbox'
 }
 $actual=(Resolve-Path -LiteralPath $dir).Path
 if((Split-Path -Parent $actual) -eq ([System.IO.Path]::GetTempPath().TrimEnd('\')) -and (Split-Path -Leaf $actual) -match '^gatekeeper-restore-[a-f0-9]{32}$'){
   Remove-Item -LiteralPath $actual -Recurse -Force
 }
}
