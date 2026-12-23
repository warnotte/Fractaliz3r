# DLSS while moving

Optional: without the files below the application runs as usual and its checkbox is greyed.
Needs Windows and an NVIDIA RTX GPU.

| file | what it is | where it comes from |
|---|---|---|
| `fzdlss.dll` | the bridge between the application and DLSS | built from `native/dlss/fzdlss.cpp` by `native/dlss/build.bat` ([how](../native/dlss/README.md)) |
| `nvngx_dlssd.dll` | DLSS Ray Reconstruction, by NVIDIA | downloaded by `native/dlss/fetch.ps1`; already there in the Windows releases |
| `NVIDIA_DLSS_LICENSE.txt` | the licence of NVIDIA's parts | downloaded with it |

In a checkout, once:

```
powershell -ExecutionPolicy Bypass -File native\dlss\fetch.ps1
```

## Licence

`nvngx_dlssd.dll`, and the part of the NVIDIA DLSS SDK linked into `fzdlss.dll`, belong to NVIDIA
Corporation. They are **not** covered by Fractaliz3r's licence: NVIDIA's own applies
(`NVIDIA_DLSS_LICENSE.txt`, or <https://github.com/NVIDIA/DLSS/blob/main/LICENSE.txt>). They are
provided for use with Fractaliz3r on NVIDIA GPUs and may not be distributed on their own,
modified or reverse engineered.

This software contains source code provided by NVIDIA Corporation.
