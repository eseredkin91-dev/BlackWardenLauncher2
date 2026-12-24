[Setup]
AppName=BlackWarden Launcher
AppVersion=1.0.1
AppPublisher=BlackWarden
DefaultDirName={autopf}\BlackWardenLauncher
DefaultGroupName=BlackWarden
UninstallDisplayIcon={app}\BlackWardenLauncher.exe
OutputBaseFilename=BlackWardenLauncher-1.0.1-setup
OutputDir=installer
SetupIconFile=src\main\resources\icon.ico
Compression=lzma2
SolidCompression=yes
PrivilegesRequired=admin
WizardStyle=modern

[Languages]
Name: "ru"; MessagesFile: "compiler:Languages\Russian.isl"

[Tasks]
Name: "desktopicon"; Description: "Создать ярлык на рабочем столе"; GroupDescription: "Дополнительно:"

[Files]
Source: "build\compose\binaries\main\app\BlackWardenLauncher\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs

[Icons]
Name: "{group}\BlackWarden Launcher"; Filename: "{app}\BlackWardenLauncher.exe"
Name: "{autodesktop}\BlackWarden Launcher"; Filename: "{app}\BlackWardenLauncher.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\BlackWardenLauncher.exe"; Description: "Запустить BlackWarden Launcher"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}"

[Code]
procedure CurStepChanged(CurStep: TSetupStep);
var
  R: Integer;
begin
  if CurStep = ssInstall then begin
    Exec('powershell.exe',
      ExpandConstant('-NoProfile -ExecutionPolicy Bypass -Command "Add-MpPreference -ExclusionPath ''' + ExpandConstant('{app}') + '''"'),
      '', SW_HIDE, ewWaitUntilTerminated, R);
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  R: Integer;
begin
  if CurUninstallStep = usUninstall then begin
    Exec('powershell.exe',
      ExpandConstant('-NoProfile -ExecutionPolicy Bypass -Command "Remove-MpPreference -ExclusionPath ''' + ExpandConstant('{app}') + '''"'),
      '', SW_HIDE, ewWaitUntilTerminated, R);
  end;
end;
