# Building fzdlss.dll again

`dlss/fzdlss.dll` is in git, ready to use: this is only for the day `fzdlss.cpp` changes, or
NVIDIA's library does. Nothing outside this project has to be kept for it.

## What to install

| | tried with | where |
|---|---|---|
| Visual Studio 2022 Community, "Desktop development with C++" | 2022 | <https://visualstudio.microsoft.com> |
| CUDA toolkit | 13.5 | <https://developer.nvidia.com/cuda-downloads> |
| git | any recent | <https://git-scm.com> |

The DLSS SDK is not in the list: `build.bat` downloads the 5 MB it needs of it (headers and one
library) from <https://github.com/NVIDIA/DLSS> to `target/dlss-sdk`, at the commit of v310.9.1.

## Build

```
native\dlss\build.bat
powershell -ExecutionPolicy Bypass -File native\dlss\fetch.ps1
```

The first writes `dlss/fzdlss.dll`, the second downloads NVIDIA's `nvngx_dlssd.dll` if it is not
there. `CUDA_PATH` names another toolkit, `DLSS_SDK` a whole copy of the SDK (its `doc` folder has
the *DLSS-RR Integration Guide*).

## Check

On an RTX card, from the project's folder:

```
mvn compile exec:java -Dexec.mainClass="org.fractalizer.test.ReconstructionProbe" -Dexec.args="presets/HYBRID_BOXBULB.frac out/dlss 960x540 3 64"
```

The images it writes while the camera moves must look like the still.

## Moving to a newer DLSS

Change the commit in `build.bat` **and** in `fetch.ps1`, with the new SHA-256 of
`nvngx_dlssd.dll` there: the two must be of the same version. Then build, fetch, check.
