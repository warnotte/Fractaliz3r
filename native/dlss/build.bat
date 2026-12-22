@echo off
rem Builds dlss\fzdlss.dll and puts NVIDIA's nvngx_dlssd.dll beside it (both ignored by git).
rem Needs Visual Studio 2022, the CUDA toolkit and the DLSS SDK (DLSS_SDK, else E:\CODEX\DLSS).
setlocal
if "%DLSS_SDK%"=="" set DLSS_SDK=E:\CODEX\DLSS
if "%CUDA_PATH%"=="" set CUDA_PATH=C:\Program Files\NVIDIA GPU Computing Toolkit\CUDA\v13.5
call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat" >nul 2>nul
cd /d %~dp0
set OUT=..\..\dlss
set TMPO=..\..\target\native
if not exist %OUT% mkdir %OUT%
if not exist %TMPO% mkdir %TMPO%
cl /nologo /LD /O2 /EHsc /MD /std:c++17 /Fo:%TMPO%\ /Fe:%OUT%\fzdlss.dll fzdlss.cpp /I "%DLSS_SDK%\include" /I "%CUDA_PATH%\include" /link /IMPLIB:%TMPO%\fzdlss.lib /LIBPATH:"%CUDA_PATH%\lib\x64" /LIBPATH:"%DLSS_SDK%\lib\Windows_x86_64\x64" cuda.lib nvsdk_ngx_d.lib opengl32.lib advapi32.lib user32.lib shell32.lib ole32.lib version.lib
if errorlevel 1 exit /b 1
copy /y "%DLSS_SDK%\lib\Windows_x86_64\rel\nvngx_dlssd.dll" %OUT% >nul
