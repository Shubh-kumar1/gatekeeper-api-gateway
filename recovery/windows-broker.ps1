param([Parameter(Mandatory)][string]$BrokerDir,[Parameter(Mandatory)][string]$WorkDir)
$ErrorActionPreference='Stop'
$cp=(Get-Content "$BrokerDir/cp.txt" -Raw).Trim().Replace('slf4j-api\1.7.36\slf4j-api-1.7.36','slf4j-api\2.0.17\slf4j-api-2.0.17')
if($cp -notmatch 'kafka-storage-4\.2\.1\.jar'){throw 'Expected Kafka 4.2.1'}
New-Item -ItemType Directory -Force "$WorkDir/compat"|Out-Null
Push-Location $WorkDir
try{
 if(!(Test-Path storage.jar)){
  Invoke-WebRequest https://repo.maven.apache.org/maven2/org/apache/kafka/kafka-storage/4.2.1/kafka-storage-4.2.1-sources.jar -OutFile storage.jar
 }
 if((Get-FileHash storage.jar).Hash -ne '4D12A239447B9C5AFE82D6BC48D76A6CD43B10B9BB7CE2486A538A025D5B17B3'){throw 'Unexpected source hash'}
 $src='org/apache/kafka/storage/internals/log/AbstractIndex.java'
 & "$env:JAVA_HOME/bin/jar.exe" xf storage.jar $src
 if($LASTEXITCODE){throw 'Source extraction failed'}
 $s=(Get-Content $src -Raw).Replace("`r","")
 $start=$s.IndexOf('    public void renameTo(File f)')
 $end=$s.IndexOf('    /**',$start)
 $replacement=@"
    // GateKeeper local Windows adaptation. Exclude readers during remapping.
    public void renameTo(File f) throws IOException {
        inLock(() -> inRemapWriteLock(() -> {
            boolean mapped = mmap != null;
            int position = mapped ? mmap.position() : 0;
            if (mapped) forceUnmap();
            try {
                Utils.atomicMoveWithFallback(file.toPath(), f.toPath(), false);
                file = f;
            } finally {
                if (mapped) {
                    createAndAssignMmap();
                    mmap.position(position);
                }
            }
        }));
    }

"@
 [IO.File]::WriteAllText((Resolve-Path $src).Path,$s.Substring(0,$start)+$replacement+$s.Substring($end))
 & "$env:JAVA_HOME/bin/javac.exe" -proc:none -cp $cp -d compat $src
 if($LASTEXITCODE){throw 'Compatibility build failed'}
 [IO.File]::WriteAllText("$WorkDir/broker.cp","$WorkDir/compat;$cp")
} finally {Pop-Location}
