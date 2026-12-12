param([string]$Serial = 'emulator-5554')
$ErrorActionPreference = 'Stop'
if ($Serial -notmatch '^emulator-[0-9]+$') { throw 'This check only supports an emulator, never a physical device.' }
$backendRoot = Split-Path -Parent $PSScriptRoot
$androidRoot = Join-Path (Split-Path -Parent $backendRoot) 'polochka-android'
$adb = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
$javaRoot = 'C:/Program Files/Android/Android Studio/jbr'
$runId = [Guid]::NewGuid().ToString('N').Substring(0, 10)
$container = 'polochka-mail-check-' + $runId
$runDirectory = Join-Path $backendRoot ('.local-tools/mail-e2e-' + $runId)
$mailDirectory = Join-Path $runDirectory 'mail'
[System.IO.Directory]::CreateDirectory($mailDirectory) | Out-Null
$processes = @()
$containerCreated = $false
$reversed = @()
$previousJava = $env:JAVA_HOME
$previousSmtp = $env:SMTP_PASSWORD
$previousPostgres = $env:POSTGRES_PASSWORD
$previousSerial = $env:ANDROID_SERIAL
$testCode = 1

function Get-CheckPort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try { return $listener.LocalEndpoint.Port } finally { $listener.Stop() }
}
function Start-CheckProcess($Executable, [string[]]$Arguments, [hashtable]$Variables, $Name) {
    $info = [System.Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $Executable
    $info.WorkingDirectory = $backendRoot
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    foreach ($argument in $Arguments) { $info.ArgumentList.Add($argument) }
    $info.Environment.Remove('SMTP_PASSWORD') | Out-Null
    foreach ($entry in $Variables.GetEnumerator()) { $info.Environment[$entry.Key] = $entry.Value }
    $child = [System.Diagnostics.Process]::Start($info)
    return @{ process = $child; stdout = $child.StandardOutput.ReadToEndAsync(); stderr = $child.StandardError.ReadToEndAsync(); name = $Name }
}
try {
    $env:JAVA_HOME = $javaRoot
    $env:SMTP_PASSWORD = $null
    $env:ANDROID_SERIAL = $Serial
    & $adb -s $Serial get-state | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Start the Android emulator first.' }
    Push-Location $backendRoot
    try {
        & .\gradlew.bat installDist
        if ($LASTEXITCODE -ne 0) { throw 'Backend distribution build failed.' }
    } finally { Pop-Location }

    $dbPassword = [Guid]::NewGuid().ToString('N')
    $env:POSTGRES_PASSWORD = $dbPassword
    docker run -d --rm --name $container -e POSTGRES_PASSWORD -e POSTGRES_DB=polochka -p '127.0.0.1::5432' postgres:17 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Unable to start the temporary database.' }
    $containerCreated = $true
    $env:POSTGRES_PASSWORD = $previousPostgres
    $databaseReady = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        docker exec $container pg_isready -U postgres -d polochka *> $null
        if ($LASTEXITCODE -eq 0) { $databaseReady = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $databaseReady) { throw 'Temporary database did not become ready.' }
    $binding = docker port $container 5432/tcp
    $dbPort = ($binding.Trim() -split ':')[-1]
    $apiPort = Get-CheckPort
    $bridgePort = Get-CheckPort
    while ($bridgePort -eq $apiPort) { $bridgePort = Get-CheckPort }
    $backend = Start-CheckProcess (Join-Path $javaRoot 'bin/java.exe') @('-cp', (Join-Path $backendRoot 'build/install/polochka/lib/*'), 'io.ktor.server.netty.EngineMain') @{
        DB_URL = "jdbc:postgresql://127.0.0.1:$dbPort/polochka"; DB_USER = 'postgres'; DB_PASSWORD = $dbPassword
        PORT = [string]$apiPort; HOST = '127.0.0.1'; MAIL_MODE = 'local'; MAIL_LOCAL_DIRECTORY = $mailDirectory
        PASSWORD_RESET_LINK = 'polochka://auth/reset-password'; EMAIL_VERIFICATION_LINK = 'polochka://auth/verify-email'
        EMAIL_CHANGE_LINK = 'polochka://auth/change-email'; FAMILY_INVITATION_LINK = 'polochka://family/invite'
    } 'backend'
    $processes += $backend
    $ready = $false
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        if ($backend.process.HasExited) { throw 'The isolated server stopped. See the local check log.' }
        try {
            $response = Invoke-WebRequest -Uri "http://127.0.0.1:$apiPort/auth/verify-email" -TimeoutSec 1
            if ($response.StatusCode -eq 200) { $ready = $true; break }
        } catch { Start-Sleep -Milliseconds 500 }
    }
    if (-not $ready) { throw 'The isolated server did not become ready.' }
    $bridge = Start-CheckProcess (Get-Command python).Source @('-m', 'http.server', [string]$bridgePort, '--bind', '127.0.0.1', '--directory', $mailDirectory) @{} 'mail-fixtures'
    $processes += $bridge
    $ready = $false
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        try { Invoke-WebRequest -Uri "http://127.0.0.1:$bridgePort/" -TimeoutSec 1 | Out-Null; $ready = $true; break }
        catch { Start-Sleep -Milliseconds 200 }
    }
    if (-not $ready) { throw 'Local mail fixture bridge did not become ready.' }
    foreach ($port in @($apiPort, $bridgePort)) {
        & $adb -s $Serial reverse "tcp:$port" "tcp:$port"
        if ($LASTEXITCODE -ne 0) { throw 'Unable to connect the emulator to the isolated test service.' }
        $reversed += $port
    }
    Write-Host 'Testing two accounts in a separate .mailtest app, with local mail and a disposable database.'
    Push-Location $androidRoot
    try {
        & .\gradlew.bat assembleDebug assembleDebugAndroidTest '-Ppolochka.testApplicationIdSuffix=.mailtest' "-Ppolochka.apiBaseUrl=http://127.0.0.1:$apiPort/"
        if ($LASTEXITCODE -ne 0) { throw 'Test APK build failed.' }
        & $adb -s $Serial install -r -t 'app/build/outputs/apk/debug/app-debug.apk'
        if ($LASTEXITCODE -ne 0) { throw 'Test app install failed.' }
        & $adb -s $Serial install -r -t 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
        if ($LASTEXITCODE -ne 0) { throw 'Test runner install failed.' }
        & $adb -s $Serial shell pm grant com.hse.polochka.mailtest android.permission.POST_NOTIFICATIONS
        # Own both installations: Gradle-managed test runs may remove them between phases.
        $flowOutput = & $adb -s $Serial shell am instrument -w -r -e class com.hse.polochka.feature.auth.MailLiveFlowTest -e keepSessionForRestart true -e mailBridgeUrl "http://127.0.0.1:$bridgePort/" com.hse.polochka.mailtest.test/androidx.test.runner.AndroidJUnitRunner
        $flowOutput | Out-Host
        $flowText = $flowOutput -join [Environment]::NewLine
        [System.IO.File]::WriteAllText((Join-Path $runDirectory 'flow.instrumentation.log'), $flowText)
        if ($LASTEXITCODE -eq 0 -and $flowText -match 'OK \(1 test\)' -and $flowText -notmatch 'FAILURES!!!|INSTRUMENTATION_FAILED') { $testCode = 0 }
        if ($testCode -eq 0) {
            & $adb -s $Serial shell am force-stop com.hse.polochka.mailtest
            $coldOutput = & $adb -s $Serial shell am instrument -w -r -e class com.hse.polochka.feature.auth.MailColdStartTest -e mailBridgeUrl "http://127.0.0.1:$bridgePort/" com.hse.polochka.mailtest.test/androidx.test.runner.AndroidJUnitRunner
            $coldOutput | Out-Host
            $coldText = $coldOutput -join [Environment]::NewLine
            [System.IO.File]::WriteAllText((Join-Path $runDirectory 'cold-start.instrumentation.log'), $coldText)
            if ($LASTEXITCODE -ne 0 -or $coldText -notmatch 'OK \(1 test\)' -or $coldText -match 'FAILURES!!!|INSTRUMENTATION_FAILED') { $testCode = 1 }
        }

        if ($testCode -eq 0) {
            & $adb -s $Serial shell am force-stop com.hse.polochka.mailtest
            $ownershipOutput = & $adb -s $Serial shell am instrument -w -r -e class com.hse.polochka.feature.family.FamilyOwnershipLiveTest -e mailBridgeUrl "http://127.0.0.1:$bridgePort/" com.hse.polochka.mailtest.test/androidx.test.runner.AndroidJUnitRunner
            $ownershipOutput | Out-Host
            $ownershipText = $ownershipOutput -join [Environment]::NewLine
            [System.IO.File]::WriteAllText((Join-Path $runDirectory 'family-ownership.instrumentation.log'), $ownershipText)
            if ($ownershipText -match 'OK \(1 test\)') {
                & $adb -s $Serial pull '/sdcard/Android/data/com.hse.polochka.mailtest/files/remove-family-member-dialog.png' (Join-Path $runDirectory 'remove-family-member-dialog.png') | Out-Host
                foreach ($screen in @('profile', 'family', 'notifications', 'security', 'application', 'food')) {
                    & $adb -s $Serial pull "/sdcard/Android/data/com.hse.polochka.mailtest/files/settings-$screen.png" (Join-Path $runDirectory "settings-$screen.png") | Out-Host
                }
            }
            if ($LASTEXITCODE -ne 0 -or $ownershipText -notmatch 'OK \(1 test\)' -or $ownershipText -match 'FAILURES!!!|INSTRUMENTATION_FAILED') { $testCode = 1 }
        }

    } finally { Pop-Location }
} finally {
    foreach ($child in $processes) {
        if (-not $child.process.HasExited) { $child.process.Kill() }
        $child.process.WaitForExit()
        [System.IO.File]::WriteAllText((Join-Path $runDirectory ($child.name + '.stdout.log')), $child.stdout.GetAwaiter().GetResult())
        [System.IO.File]::WriteAllText((Join-Path $runDirectory ($child.name + '.stderr.log')), $child.stderr.GetAwaiter().GetResult())
        $child.process.Dispose()
    }
    foreach ($port in $reversed) { & $adb -s $Serial reverse --remove "tcp:$port" | Out-Null }
    if ($containerCreated) { docker rm -f $container | Out-Null }
    if ($reversed.Count -gt 0) {
        & $adb -s $Serial uninstall 'com.hse.polochka.mailtest.test' *> $null
        & $adb -s $Serial uninstall 'com.hse.polochka.mailtest' *> $null
    }
    $env:JAVA_HOME = $previousJava
    $env:SMTP_PASSWORD = $null
    $env:POSTGRES_PASSWORD = $previousPostgres
    $env:ANDROID_SERIAL = $previousSerial
    # Restore the ordinary debug artifact; do not install it or alter its existing data.
    Push-Location $androidRoot
    try { & .\gradlew.bat assembleDebug | Out-Host } finally { Pop-Location }
    $env:SMTP_PASSWORD = $previousSmtp
    Write-Host "Isolated check logs: $runDirectory"
}
exit $testCode
