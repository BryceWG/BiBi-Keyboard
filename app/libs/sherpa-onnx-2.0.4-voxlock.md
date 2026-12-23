# sherpa-onnx 2.0.4 Cohere v2 + VoxLock AAR

## Provenance

- Upstream source (fixed post-v2.0.4 revision): `k2-fsa/sherpa-onnx` commit
  `543a4ad07775f3bfc20ff17610848a23c19eba9f` (after the v2.0.4 tag; PR #4535,
  including PR #4481 `6c0b71b6` and PR #4493 `a41abab9`, adding Cohere
  Transcribe 2.0 Nano v2 support).
- VoxLock patch: `app/libs/sherpa-onnx-2.0.4-cohere2-voxlock.patch`
  (SHA-256 `b9f0c600ba0021ec88ab8914d5ed321b7e14bd47e85f474e246faafbe05d6735`), applied with `patch -p1` from the source root.
  It reuses saved VoxLock enrollment tensors across sessions and keeps the
  existing flush/reset behavior.
- Base AAR: official `sherpa-onnx-2.0.4.aar` from
  `https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar`
  (SHA-256 `1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc`).
- Output AAR: `app/libs/sherpa-onnx-2.0.4.aar`
  (SHA-256 `c97bfe412811b8928dbec35a26d766a8fa24aeaa815152d19208c164ede16fb3`, 58585193 bytes).
  The filename follows the repository's `sherpa-onnx-<version>.aar` convention;
  its bytes contain the post-v2.0.4 Cohere v2 support and the VoxLock patch.
- Only `jni/<abi>/libsherpa-onnx-c-api.so` and `jni/<abi>/libsherpa-onnx-jni.so`
  are replaced in the base AAR. `classes.jar`, `libsherpa-onnx-cxx-api.so`,
  `libonnxruntime.so`, `AndroidManifest.xml`, `proguard.txt`, `R.txt` and
  `META-INF` are copied unchanged from the official v2.0.4 AAR. The JNI and
  Java API sources have no changes between v2.0.4 and the source commit.

## Build environment

- Windows Android SDK NDK `29.0.14206865`
- CMake `3.31.6`
- Ninja `1.12.1`
- Out-of-tree build under Windows path
  `E:\CodeSpace\Temp\bibi-sherpa-cohere-work` (not stored in the APK repository).

### Configure and build

Run from the patched source root with Windows NDK/CMake/Ninja paths:

```bash
CMAKE=/mnt/c/Users/Bryce/AppData/Local/Android/Sdk/cmake/3.31.6/bin/cmake.exe
for ABI in arm64-v8a armeabi-v7a x86 x86_64; do
  "$CMAKE" -G Ninja \
    -S "E:/CodeSpace/Temp/bibi-sherpa-cohere-work/src" \
    -B "E:/CodeSpace/Temp/bibi-sherpa-cohere-work/build-$ABI" \
    -DCMAKE_MAKE_PROGRAM="C:/Users/Bryce/AppData/Local/Android/Sdk/cmake/3.31.6/bin/ninja.exe" \
    -DCMAKE_TOOLCHAIN_FILE="C:/Users/Bryce/AppData/Local/Android/Sdk/ndk/29.0.14206865/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-21 \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
    -DSHERPA_ONNX_ENABLE_PYTHON=OFF -DSHERPA_ONNX_ENABLE_TESTS=OFF \
    -DSHERPA_ONNX_ENABLE_CHECK=OFF -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF \
    -DSHERPA_ONNX_ENABLE_JNI=ON -DSHERPA_ONNX_ENABLE_C_API=ON \
    -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF -DSHERPA_ONNX_ENABLE_GPU=OFF \
    -DSHERPA_ONNX_ENABLE_WASM=OFF -DSHERPA_ONNX_ENABLE_BINARY=OFF \
    -DSHERPA_ONNX_ENABLE_TTS=ON -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=ON \
    -DSHERPA_ONNX_LINK_LIBSTDCPP_STATICALLY=OFF -DSHERPA_ONNX_ENABLE_SANITIZER=OFF \
    -DSHERPA_ONNX_BUILD_C_API_EXAMPLES=OFF -DSHERPA_ONNX_ENABLE_RKNN=OFF \
    -DSHERPA_ONNX_ENABLE_AXERA=OFF -DSHERPA_ONNX_ENABLE_AXCL=OFF \
    -DSHERPA_ONNX_ENABLE_ASCEND_NPU=OFF -DSHERPA_ONNX_ENABLE_QNN=OFF \
    -DSHERPA_ONNX_ENABLE_SPACEMIT=OFF
  "$CMAKE" --build "E:/CodeSpace/Temp/bibi-sherpa-cohere-work/build-$ABI" \
    --target sherpa-onnx-c-api sherpa-onnx-jni -j 8
  /mnt/c/Users/Bryce/AppData/Local/Android/Sdk/ndk/29.0.14206865/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe \
    --strip-unneeded "E:/CodeSpace/Temp/bibi-sherpa-cohere-work/build-$ABI/lib/libsherpa-onnx-c-api.so" \
    "E:/CodeSpace/Temp/bibi-sherpa-cohere-work/build-$ABI/lib/libsherpa-onnx-jni.so"
done
```

Then copy the stripped `libsherpa-onnx-c-api.so` and `libsherpa-onnx-jni.so` for
each ABI into the official v2.0.4 AAR, replacing the two matching entries per
ABI and preserving all other entries and metadata.

## Stripped library digests

| ABI | `libsherpa-onnx-c-api.so` SHA-256 (bytes) | `libsherpa-onnx-jni.so` SHA-256 (bytes) |
|---|---|---|
| `arm64-v8a` | `2984262bc95384f8b9edafa66b9acd01b15df7ba7ca132afb8538f6ef16ece78` (6733936) | `9d326eee8f91b344ff135026aaa3da84cb0848904fdba9ff4b35488456309579` (7146712) |
| `armeabi-v7a` | `82003ab30c78f2497c7c4855f9175a6117342d3b658a20df0a7b68e3e1755fc2` (4792084) | `a7a2a25b0c08401cf8211f3a3a2bc9ade13ba020a475493f745530d0ce8b0766` (5096340) |
| `x86` | `24a97798be51f2943f6ec19fa34a7e4b62061cfa14eb3e5fa4ec7e535ac708a5` (7499944) | `3f22d52327366799bf3009a13e626e32c89622d1fad3fec7fe50a7a663b0e9e7` (7916144) |
| `x86_64` | `6f1e40f25b4f2c5d621245ff5fc04aeeb1f33754b96859a53c228ab0ec6961b3` (7343088) | `cb4854ebf2f27d6bd37f6f7117b0a2f66d3e8af075c37e701a50d256650bb6f1` (7722064) |

## Verification

- Upstream Linux CLI built from the same patched source and run with the exact
  INT8 and FP32 Cohere Transcribe 2.0 Nano model files:
  - INT8, language `zh`: `这是一个伪流失预览测试。测试一下这个模型能不能用。`
  - INT8, language `auto`: same output
  - FP32, language `zh`: same output
  - FP32, language `auto`: same output
- Android device acceptance gate: the host preview APK built with this AAR must
  produce non-empty offline transcription with both the INT8 and FP32 variants.
