# Installeur Windows de l'app montre Poignet, sans Mac : prépare WatchBridge (logiciel libre, MIT,
# https://github.com/AdminZachary/WatchBridge) et le paquet Poignet.ipa, puis lance WatchBridge.
# Relancez-le quand vous voulez : il met WatchBridge et Poignet à jour s'il y a du nouveau.
#   Double-clic sur « Installer Poignet sur la montre (Windows).cmd » à la racine du dépôt.
param(
    # Dépôt GitHub (public) qui publie les versions de Poignet (APK + IPA).
    [string]$Repo = "Avimuller1102/poignet"
)
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$Dir = Join-Path $env:LOCALAPPDATA "Poignet"
$Headers = @{ "User-Agent" = "Poignet-installeur"; "Accept" = "application/vnd.github+json" }
New-Item -ItemType Directory -Force -Path $Dir | Out-Null

function Etape($t) { Write-Host "`n> $t" -ForegroundColor Cyan }
function Ok($t) { Write-Host "  OK  $t" -ForegroundColor Green }
function Info($t) { Write-Host "  $t" }
function Fin($t) { Write-Host "`n  $t" -ForegroundColor Red; Read-Host "Appuyez sur Entrée pour fermer"; exit 1 }

# 1. Service Apple (USB et Wi-Fi vers l'iPhone) ───────────────────────────────
Etape "1/4 Service Apple Mobile Device"
$svc = Get-Service -Name "Apple Mobile Device Service" -ErrorAction SilentlyContinue
if (-not $svc) {
    Info "Il manque l'app gratuite « Apple Devices » (Microsoft Store) : elle fournit le pilote de l'iPhone."
    $winget = Get-Command winget -ErrorAction SilentlyContinue
    if ($winget) {
        Info "Installation automatique…"
        & winget install --id 9NP83LWLPZ9K --source msstore --accept-package-agreements --accept-source-agreements | Out-Host
    } else {
        Start-Process "ms-windows-store://pdp/?productid=9NP83LWLPZ9K"
        Read-Host "  Installez « Apple Devices » dans le Store qui vient de s'ouvrir, puis appuyez sur Entrée"
    }
    $svc = Get-Service -Name "Apple Mobile Device Service" -ErrorAction SilentlyContinue
    if (-not $svc) { Fin "Service toujours absent. Installez « Apple Devices » (ou iTunes) puis relancez ce programme." }
}
if ($svc.Status -ne "Running") { try { Start-Service $svc.Name } catch { Info "Démarrage du service refusé : redémarrez le PC si l'iPhone n'est pas détecté." } }
Ok "Service Apple présent"

# 2. WatchBridge ──────────────────────────────────────────────────────────────
Etape "2/4 WatchBridge (installe et renouvelle l'app sur la montre)"
$wbDir = Join-Path $Dir "WatchBridge"
$wbTagFile = Join-Path $Dir "watchbridge-version.txt"
try {
    $rel = Invoke-RestMethod -Headers $Headers "https://api.github.com/repos/AdminZachary/WatchBridge/releases/latest"
    $asset = $rel.assets | Where-Object { $_.name -eq "watchbridge-windows.zip" } | Select-Object -First 1
    $have = if (Test-Path $wbTagFile) { Get-Content $wbTagFile } else { "" }
    if ($asset -and ($have -ne $rel.tag_name -or -not (Test-Path $wbDir))) {
        Info "Téléchargement de WatchBridge $($rel.tag_name)…"
        $zip = Join-Path $Dir "watchbridge-windows.zip"
        Invoke-WebRequest -Headers $Headers -Uri $asset.browser_download_url -OutFile $zip
        if (Test-Path $wbDir) { Remove-Item -Recurse -Force $wbDir }
        Expand-Archive -Path $zip -DestinationPath $wbDir -Force
        Remove-Item $zip
        Get-ChildItem -Recurse $wbDir | Unblock-File
        Set-Content -Path $wbTagFile -Value $rel.tag_name
    }
} catch {
    if (-not (Test-Path $wbDir)) { Fin "Téléchargement de WatchBridge impossible ($($_.Exception.Message)). Vérifiez la connexion Internet." }
    Info "Pas de mise à jour possible pour l'instant ; on garde la version installée."
}
$exe = Get-ChildItem -Recurse -Filter "WatchBridge.exe" $wbDir | Select-Object -First 1
if (-not $exe) { Fin "WatchBridge.exe introuvable dans $wbDir." }
Ok "WatchBridge prêt : $($exe.FullName)"

# 3. Paquet Poignet.ipa ───────────────────────────────────────────────────────
Etape "3/4 App Poignet pour la montre"
$ipaPath = Join-Path $Dir "Poignet.ipa"
$ipaTagFile = Join-Path $Dir "poignet-version.txt"
try {
    $prel = Invoke-RestMethod -Headers $Headers "https://api.github.com/repos/$Repo/releases/latest"
    $ipa = $prel.assets | Where-Object { $_.name -like "*.ipa" } | Select-Object -First 1
    $have = if (Test-Path $ipaTagFile) { Get-Content $ipaTagFile } else { "" }
    if ($ipa -and ($have -ne $prel.tag_name -or -not (Test-Path $ipaPath))) {
        Info "Téléchargement de Poignet $($prel.tag_name)…"
        Invoke-WebRequest -Headers $Headers -Uri $ipa.browser_download_url -OutFile $ipaPath
        Set-Content -Path $ipaTagFile -Value $prel.tag_name
        Ok "Nouvelle version : réinstallez-la dans WatchBridge (étape 4 ci-dessous)."
    } elseif (-not $ipa -and -not (Test-Path $ipaPath)) {
        Info "La dernière version publiée ne contient pas encore de fichier .ipa."
    }
} catch {
    Info "Versions de $Repo inaccessibles (dépôt privé ou pas de connexion)."
}
if (-not (Test-Path $ipaPath)) {
    Info "Récupérez Poignet.ipa à la main : GitHub › Actions › dernier « build » réussi › artefact « Poignet-ipa »,"
    Info "décompressez-le et copiez le fichier .ipa ici sous le nom :"
    Info "    $ipaPath"
    Start-Process explorer.exe $Dir
    Read-Host "  Puis appuyez sur Entrée"
    if (-not (Test-Path $ipaPath)) { Fin "Poignet.ipa introuvable." }
}
Ok "Paquet prêt : $ipaPath"

# 4. Raccourci + lancement ────────────────────────────────────────────────────
Etape "4/4 Raccourci « Renouveler Poignet » sur le Bureau"
$lnk = Join-Path ([Environment]::GetFolderPath("Desktop")) "Renouveler Poignet (montre).lnk"
$sh = New-Object -ComObject WScript.Shell
$s = $sh.CreateShortcut($lnk)
$s.TargetPath = $exe.FullName
$s.WorkingDirectory = $exe.DirectoryName
$s.Description = "Réinstalle l'app Poignet sur l'Apple Watch (compte Apple gratuit : tous les 7 jours)"
$s.Save()
Ok "Raccourci créé"

Write-Host @"

  PREMIÈRE FOIS (câble USB, 10 minutes)
   1. Branchez l'iPhone jumelé à la montre, déverrouillez-le, touchez « Se fier ». Montre au poignet.
   2. Dans WatchBridge : choisissez l'iPhone, puis « Set up Wi-Fi » (pour ne plus avoir besoin du câble).
   3. Préparez le mode développeur de la montre : activez-le sur la montre quand elle le propose,
      redémarrez-la, confirmez, puis « Revérifier ». (Sur l'iPhone aussi : Réglages › Confidentialité
      et sécurité › Mode développeur.)
   4. Connectez-vous avec votre identifiant Apple (gratuit) et cochez l'enregistrement du mot de passe.
   5. Choisissez le fichier : $ipaPath  puis installez.
   6. Sur la montre : Réglages › Général › VPN et gestion de l'appareil › faites confiance à votre identifiant,
      puis ouvrez Poignet et scannez le QR code avec le téléphone Android.

  ENSUITE, UNE FOIS PAR SEMAINE (2 minutes, sans câble) — la montre vous prévient la veille :
   double-clic sur « Renouveler Poignet (montre) » sur le Bureau › iPhone (Wi-Fi) › même fichier › Installer.
   (WatchBridge ne sait pas encore renouveler seul une app montre ; le relais iPhone, lui, n'expire jamais.)

"@
Start-Process -FilePath $exe.FullName -WorkingDirectory $exe.DirectoryName
Read-Host "WatchBridge est ouvert. Appuyez sur Entrée pour fermer cette fenêtre"
