param(
    [Parameter(Mandatory = $true)]
    [string]$Address,
    [Parameter(Mandatory = $true)]
    [string]$JavaExe
)

$ErrorActionPreference = 'Stop'
$mailCheckRoot = Split-Path -Parent $PSScriptRoot
$mailCheckLibrary = Join-Path $mailCheckRoot 'build/install/polochka/lib'
$mailCheckStateDirectory = Join-Path $mailCheckRoot '.local-tools'
$mailCheckStatePath = Join-Path $mailCheckStateDirectory 'mail-check-status.json'

function Write-MailCheckState([string]$State) {
    [System.IO.Directory]::CreateDirectory($mailCheckStateDirectory) | Out-Null
    @{ status = $State; timestamp = [DateTimeOffset]::UtcNow.ToString('o') } |
        ConvertTo-Json -Compress | Set-Content -LiteralPath $mailCheckStatePath -Encoding utf8
}

if (-not (Test-Path -LiteralPath $JavaExe -PathType Leaf)) { throw 'Java executable not found' }
if (-not (Test-Path -LiteralPath $mailCheckLibrary -PathType Container)) { throw 'Run gradlew installDist before testing mail' }
if ($Address -notmatch '^[^\s@]+@[^\s@]+\.[^\s@]+$') { throw 'Invalid mailbox address' }

$Host.UI.RawUI.WindowTitle = 'Полочка — проверка Mail.ru'
Write-Host "Проверка служебного ящика: $Address"
Write-Host 'Будет отправлено ОДНО тестовое письмо на этот же адрес через Mail.ru.'
Write-Host 'Вставьте пароль внешнего приложения с правом только отправки. Не основной пароль.'
Write-Host 'Символы пароля скрыты. Пароль не записывается в файл или историю команд.'
Write-MailCheckState 'awaiting_password'

$mailCheckSecret = $null
$mailCheckStartInfo = $null
$mailCheckProcess = $null
try {
    $mailCheckSecret = Read-Host 'Пароль приложения' -AsSecureString
    if ($mailCheckSecret.Length -eq 0) { throw 'Empty application password' }
    $mailCheckStartInfo = [System.Diagnostics.ProcessStartInfo]::new()
    $mailCheckStartInfo.FileName = $JavaExe
    $mailCheckStartInfo.WorkingDirectory = $mailCheckRoot
    $mailCheckStartInfo.UseShellExecute = $false
    $mailCheckStartInfo.ArgumentList.Add('-cp')
    $mailCheckStartInfo.ArgumentList.Add((Join-Path $mailCheckLibrary '*'))
    $mailCheckStartInfo.ArgumentList.Add('com.hse.mail.MailCheckKt')
    $mailCheckStartInfo.Environment['MAIL_CHECK_ADDRESS'] = $Address.Trim()
    $mailCheckStartInfo.Environment['SMTP_PASSWORD'] = [System.Net.NetworkCredential]::new('', $mailCheckSecret).Password
    Write-MailCheckState 'checking'
    $mailCheckProcess = [System.Diagnostics.Process]::Start($mailCheckStartInfo)
    $mailCheckStartInfo.Environment.Remove('SMTP_PASSWORD') | Out-Null
    $mailCheckSecret.Dispose()
    $mailCheckSecret = $null
    if (-not $mailCheckProcess.WaitForExit(60000)) {
        # Stop only the exact standalone Java process created above, never the server.
        $mailCheckProcess.Kill()
        Write-MailCheckState 'timeout'
        Write-Host 'Проверка не завершилась за минуту. Сервер и БД не затронуты.'
    } else {
        switch ($mailCheckProcess.ExitCode) {
            0 {
                Write-MailCheckState 'accepted'
                Write-Host 'Mail.ru принял тестовое письмо. Проверьте Входящие и Спам.' -ForegroundColor Green
                Write-Host 'Принятие сервером ещё не подтверждает получение в ящик.'
            }
            3 {
                Write-MailCheckState 'authentication_failed'
                Write-Host 'Вход по SMTP отклонён. Проверьте адрес, пароль приложения и разрешение отправки.'
            }
            default {
                Write-MailCheckState 'not_confirmed'
                Write-Host 'Отправка не подтверждена. Секретные подробности ошибки не выводятся.'
            }
        }
    }
} catch {
    Write-MailCheckState 'input_or_runtime_error'
    Write-Host 'Проверка не выполнена. Пароль не сохранялся. При необходимости запустите её снова.'
} finally {
    if ($null -ne $mailCheckStartInfo) { $mailCheckStartInfo.Environment.Remove('SMTP_PASSWORD') | Out-Null }
    if ($null -ne $mailCheckSecret) { $mailCheckSecret.Dispose() }
    if ($null -ne $mailCheckProcess) { $mailCheckProcess.Dispose() }
}
