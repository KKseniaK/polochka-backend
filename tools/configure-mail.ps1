param(
    [ValidateSet('Local', 'Smtp', 'Disabled')]
    [string]$Mode = 'Local',
    [string]$ResetLink = '',
    [string]$VerificationLink = '',
    [string]$EmailChangeLink = '',
    [string]$InvitationLink = '',
    [ValidateSet('MailRu', 'Yandex')]
    [string]$Provider = 'MailRu',
    [string]$Address = ''
)

if ($MyInvocation.InvocationName -ne '.') {
    throw 'Run with dot-sourcing: . .\tools\configure-mail.ps1 -Mode Local'
}

if ($Mode -eq 'Smtp') {
    $mailLink = $null
    if (-not [Uri]::TryCreate($ResetLink, [UriKind]::Absolute, [ref]$mailLink) -or
        $mailLink.Scheme -ne 'https' -or -not $mailLink.Host -or
        $mailLink.UserInfo -or $mailLink.Query -or $mailLink.Fragment) {
        throw 'Provide your public HTTPS recovery URL without query, fragment or credentials.'
    }
    $verificationUri = $null
    if (-not [Uri]::TryCreate($VerificationLink, [UriKind]::Absolute, [ref]$verificationUri) -or
        $verificationUri.Scheme -ne 'https' -or -not $verificationUri.Host -or
        $verificationUri.UserInfo -or $verificationUri.Query -or $verificationUri.Fragment) {
        throw 'Provide your public HTTPS email verification URL without query, fragment or credentials.'
    }
    if (-not $EmailChangeLink) { $EmailChangeLink = $verificationUri.GetLeftPart([UriPartial]::Authority) + '/auth/change-email' }
    if (-not $InvitationLink) { $InvitationLink = $verificationUri.GetLeftPart([UriPartial]::Authority) + '/family/invite' }
    foreach ($linkValue in @($EmailChangeLink, $InvitationLink)) {
        $checkedUri = $null
        if (-not [Uri]::TryCreate($linkValue, [UriKind]::Absolute, [ref]$checkedUri) -or
            $checkedUri.Scheme -ne 'https' -or -not $checkedUri.Host -or
            $checkedUri.UserInfo -or $checkedUri.Query -or $checkedUri.Fragment) {
            throw 'Provide HTTPS email change and invitation links without query, fragment or credentials.'
        }
    }
    $mailAddress = if ($Address) { $Address.Trim() } else { (Read-Host 'Project sender email').Trim() }
    if ($mailAddress -notmatch '^[^\s@]+@[^\s@]+\.[^\s@]+$') { throw 'Invalid sender email' }
    $mailLogin = if ($Provider -eq 'MailRu') {
        $mailAddress
    } else {
        (Read-Host 'Yandex SMTP login (mailbox name before @ for a yandex.ru address)').Trim()
    }
    if (-not $mailLogin) { throw 'SMTP login is required' }
    $mailSecret = Read-Host 'Mail application password' -AsSecureString
    try {
        if ($mailSecret.Length -eq 0) { throw 'Application password is required' }
        $env:SMTP_PASSWORD = [System.Net.NetworkCredential]::new('', $mailSecret).Password
    } finally { $mailSecret.Dispose() }
    $env:MAIL_FROM = $mailAddress
    $env:SMTP_USERNAME = $mailLogin
    $env:SMTP_HOST = if ($Provider -eq 'MailRu') { 'smtp.mail.ru' } else { 'smtp.yandex.ru' }
    $env:SMTP_PORT = '465'
    $env:SMTP_SECURITY = 'ssl'
    $env:PASSWORD_RESET_LINK = $ResetLink
    $env:EMAIL_VERIFICATION_LINK = $VerificationLink
    $env:EMAIL_CHANGE_LINK = $EmailChangeLink
    $env:FAMILY_INVITATION_LINK = $InvitationLink
    $env:MAIL_MODE = 'smtp'
} else {
    [Environment]::SetEnvironmentVariable('SMTP_PASSWORD', $null, 'Process')
    [Environment]::SetEnvironmentVariable('SMTP_USERNAME', $null, 'Process')
    if ($Mode -eq 'Local') {
        $env:MAIL_MODE = 'local'
        $env:MAIL_LOCAL_DIRECTORY = Join-Path (Split-Path -Parent $PSScriptRoot) '.local-mail'
        $env:PASSWORD_RESET_LINK = 'polochka://auth/reset-password'
        $env:EMAIL_VERIFICATION_LINK = 'polochka://auth/verify-email'
        $env:EMAIL_CHANGE_LINK = 'polochka://auth/change-email'
        $env:FAMILY_INVITATION_LINK = 'polochka://family/invite'
    } else {
        $env:MAIL_MODE = 'disabled'
    }
}
Write-Host 'Mail configuration applied to this PowerShell only. No messages sent.'
