# Motion Vault (Milestone 1 — Native CI Skeleton)

100% offline Android VFX studio (`minSdk 34`, `arm64-v8a`, 16 KB page-size aligned, OpenGL ES 3.2) combining:
- **Cutout Studio** (EdgeTAM + SAM 2.1 Tiny + Guided-Filter Edge Snap)
- **Stabilizer Studio** (OpenCV `videostab` + Eigen 3 Subspace CPW + 16×9 MeshFlow + L1 + Mirror/Blurred Mirror Borders)
- **Cinema Motion Blur Studio** (180° Optical Flow + Auto Scene-Cut Reset + Zero-Halo Subject Isolation)

## Quick Start (GitHub Actions CI)
1. Create a new GitHub repository named `Motion-Vault`.
2. Extract this archive into your repo root, commit, and push to `main`.
3. Open **Actions → Build Motion Vault APK (M1)** (first build compiles & caches OpenCV `videostab` in ~5–7 min; subsequent builds take ~1 min).
4. Download `MotionVault-M1-arm64-release` and install `app-release.apk` on your Android 14+ phone.
5. Open **Motion Vault** to verify all green native health checks (`OpenCV videostab`, `ximgproc Guided Filter`, `Eigen 3`, `FFmpegKit 16KB`, `ONNX Runtime`, and `OpenGL ES 3.2`).
