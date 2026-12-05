@echo off
setlocal
cd /d "%~dp0"
set "LINEPASTE_CSC=%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if not exist "%LINEPASTE_CSC%" set "LINEPASTE_CSC=%WINDIR%\Microsoft.NET\Framework\v4.0.30319\csc.exe"
if not exist "%LINEPASTE_CSC%" (
  echo .NET Framework C# compiler was not found.
  pause
  exit /b 1
)
for %%F in (*.manifest) do set "LINEPASTE_MANIFEST=%%~fF"
"%LINEPASTE_CSC%" /nologo /target:winexe /platform:anycpu /optimize+ /codepage:65001 /r:System.Windows.Forms.dll /r:System.Drawing.dll /win32manifest:"%LINEPASTE_MANIFEST%" /out:LinePaste.new.exe *.cs
if errorlevel 1 (
  echo Build failed.
  pause
  exit /b 1
)
echo Build complete: LinePaste.new.exe
pause
