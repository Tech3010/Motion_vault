# Motion Vault (Milestone 1 — Native CI Skeleton)

100% offline Android VFX studio (`minSdk 34`, `arm64-v8a`, 16 KB page-size aligned, OpenGL ES 3.2) combining:
- **Cutout Studio** (EdgeTAM + SAM 2.1 Tiny + Guided-Filter Edge Snap)
- **Stabilizer Studio** (OpenCV `videostab` + Eigen 3 Subspace CPW + 16×9 MeshFlow + L1 + Mirror/Blurred Mirror Borders)
- **Cinema Motion Blur Studio** (180° Optical Flow + Auto Scene-Cut Reset + Zero-Halo Subject Isolation)
