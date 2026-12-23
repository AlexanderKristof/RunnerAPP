; Inno Setup: iscc /DAppVersion=1.0.0 installer.iss  ->  dist/RunnerAPP-Setup-1.0.0.exe
#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
[Setup]
AppId={{7B0B7B52-6E0F-4B0F-9B7E-2C1B5B1F6A10}
AppName=RunnerAPP
AppVersion={#AppVersion}
AppPublisher=RunnerAPP
DefaultDirName={autopf}\RunnerAPP
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
OutputDir=dist
OutputBaseFilename=RunnerAPP-Setup-{#AppVersion}
SetupIconFile=runnerapp\assets\icon.ico
UninstallDisplayIcon={app}\RunnerAPP.exe
Compression=lzma2
SolidCompression=yes
WizardStyle=modern

[Languages]
Name: "hu"; MessagesFile: "compiler:Languages\Hungarian.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; Flags: unchecked

[InstallDelete]
Type: filesandordirs; Name: "{app}\_internal"

[Files]
Source: "dist\RunnerAPP\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\RunnerAPP"; Filename: "{app}\RunnerAPP.exe"; IconFilename: "{app}\_internal\runnerapp\assets\icon.ico"
; frissítéskor nem nyúlunk hozzá: az újra létrehozott ikon elveszítené a helyét az asztalon
Name: "{autodesktop}\RunnerAPP"; Filename: "{app}\RunnerAPP.exe"; IconFilename: "{app}\_internal\runnerapp\assets\icon.ico"; Tasks: desktopicon; Check: not Updating

[Registry]
; az appban bekapcsolt automatikus indítás eltávolítása törléskor
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: none; ValueName: "RunnerAPP"; Flags: uninsdeletevalue dontcreatekey

[Run]
Filename: "{app}\RunnerAPP.exe"; Description: "{cm:LaunchProgram,RunnerAPP}"; Flags: nowait postinstall skipifsilent
; a programból indított frissítés után magától újraindul
Filename: "{app}\RunnerAPP.exe"; Flags: nowait; Check: FromApp

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/F /IM RunnerAPP.exe"; Flags: runhidden; RunOnceId: "StopApp"

[Code]
var
  HadApp: Boolean;

function Updating: Boolean;
begin
  Result := HadApp;
end;

function FromApp: Boolean;
begin
  Result := ExpandConstant('{param:FRISSITES|0}') = '1';
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var R: Integer;
begin
  HadApp := FileExists(ExpandConstant('{app}\RunnerAPP.exe')); { még a fájlok másolása előtt }
  { frissítéskor a tálcán futó példányt le kell állítani; az adatbázis ezt biztonságosan kezeli }
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM RunnerAPP.exe', '', SW_HIDE, ewWaitUntilTerminated, R);
  Sleep(1500); { a webes nézetek segédfolyamatai is kilépjenek, mielőtt a fájljaikat cseréljük }
  Result := '';
end;
