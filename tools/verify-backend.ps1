# Run from PowerShell with Docker Desktop and Java 21 available.
# The database is temporary and is not connected to the developer's PostgreSQL.
$ErrorActionPreference = 'Stop'
$containerName = 'polochka-check-' + [Guid]::NewGuid().ToString('N').Substring(0, 8)
$environmentNames = 'POSTGRES_PASSWORD', 'DB_PASSWORD', 'DB_USER', 'DB_URL'
$previousEnvironment = @{}
foreach ($name in $environmentNames) {
    $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$created = $false
$buildCode = 1
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $env:POSTGRES_PASSWORD = [Guid]::NewGuid().ToString('N')
    $env:DB_PASSWORD = $env:POSTGRES_PASSWORD
    $env:DB_USER = 'postgres'
    docker run -d --rm --name $containerName -e POSTGRES_PASSWORD -e POSTGRES_DB=polochka -p '127.0.0.1::5432' postgres:17 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Unable to start the temporary PostgreSQL container.' }
    $created = $true
    $binding = docker port $containerName 5432/tcp
    if ($LASTEXITCODE -ne 0) { throw 'Unable to determine the temporary database port.' }
    $port = ($binding.Trim() -split ':')[-1]
    $env:DB_URL = 'jdbc:postgresql://127.0.0.1:' + $port + '/polochka'
    $ready = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        docker exec $containerName pg_isready -U postgres -d polochka *> $null
        if ($LASTEXITCODE -eq 0) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw 'The temporary PostgreSQL database did not become ready.' }
    & .\gradlew.bat clean build --no-configuration-cache --no-build-cache
    $buildCode = $LASTEXITCODE
} finally {
    if ($created) { docker rm -f $containerName | Out-Null }
    foreach ($name in $environmentNames) {
        [Environment]::SetEnvironmentVariable($name, $previousEnvironment[$name], 'Process')
    }
    Pop-Location
}
exit $buildCode
