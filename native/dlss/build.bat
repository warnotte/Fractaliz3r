@echo off
rem Builds dlss\fzdlss.dll (kept in git: run this only after changing fzdlss.cpp). NVIDIA's own
rem library is not built here: fetch.ps1 downloads it.
rem Needs git, Visual Studio 2022 (C++) and the CUDA toolkit: see README.md beside this file.
rem The few files of NVIDIA's DLSS SDK it links with are downloaded to target\dlss-sdk the first
rem time, in the version fetch.ps1 names; set DLSS_SDK to use a copy of the whole SDK instead.
setlocal
set COMMIT=374959484e79a640feaba44c93ac8cfb0a03f5b5
if "%DLSS_SDK%"=="" (
    set DLSS_SDK=%~dp0..\..\target\dlss-sdk
    if not exist "%~dp0..\..\target\dlss-sdk\lib\Windows_x86_64\x64\nvsdk_ngx_s.lib" call :sdk || exit /b 1
)
if "%CUDA_PATH%"=="" set CUDA_PATH=C:\Program Files\NVIDIA GPU Computing Toolkit\CUDA\v13.5
if not exist "%CUDA_PATH%\include\cuda.h" echo CUDA toolkit not found: %CUDA_PATH% & exit /b 1
call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat" >nul 2>nul
cd /d %~dp0
set OUT=..\..\dlss
set TMPO=..\..\target\native
if not exist %OUT% mkdir %OUT%
if not exist %TMPO% mkdir %TMPO%
cl /nologo /LD /O2 /EHsc /MT /std:c++17 /Fo:%TMPO%\ /Fe:%OUT%\fzdlss.dll fzdlss.cpp /I "%DLSS_SDK%\include" /I "%CUDA_PATH%\include" /link /IMPLIB:%TMPO%\fzdlss.lib /LIBPATH:"%CUDA_PATH%\lib\x64" /LIBPATH:"%DLSS_SDK%\lib\Windows_x86_64\x64" cuda.lib nvsdk_ngx_s.lib opengl32.lib advapi32.lib user32.lib shell32.lib ole32.lib version.lib
exit /b %errorlevel%

:sdk
set SDK=%~dp0..\..\target\dlss-sdk
echo Downloading the DLSS SDK's headers and library from NVIDIA...
if exist "%SDK%" rmdir /s /q "%SDK%"
git init -q "%SDK%" || exit /b 1
git -C "%SDK%" remote add origin https://github.com/NVIDIA/DLSS.git || exit /b 1
git -C "%SDK%" sparse-checkout set --no-cone /include/ /LICENSE.txt /lib/Windows_x86_64/x64/nvsdk_ngx_s.lib || exit /b 1
git -C "%SDK%" fetch -q --depth 1 --filter=blob:none origin %COMMIT% || exit /b 1
git -C "%SDK%" checkout -q FETCH_HEAD || exit /b 1
rmdir /s /q "%SDK%\.git"
exit /b 0
