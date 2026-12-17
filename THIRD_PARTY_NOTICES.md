# Third Party Notices

## Giac/Xcas

The project includes the `giac-2.1.0` source tree and builds selected Giac core sources into the Android native library.

- Project: Giac/Xcas
- Author: Bernard Parisse and contributors
- License files in this repository: `giac-2.1.0/COPYING`, `giac-2.1.0/src/COPYING`
- Integration status: Android `arm64-v8a` debug builds link the Giac native core through CMake/JNI. The source tree also remains available for future backend work.

## AndroidX and Jetpack Compose

CalculatorPlus uses AndroidX, Jetpack Compose, and Material 3 libraries through Gradle dependencies. These components are distributed under their respective Android Open Source Project licenses, primarily Apache License 2.0.

## GNU MP (GMP) and GNU MPFR

The Android native Giac build links prebuilt static libraries for GMP 6.3.0 and MPFR 4.2.2 (`arm64-v8a`), replacing LibTomMath for full arbitrary-precision integer and floating-point arithmetic.

- Projects: GNU Multiple Precision Arithmetic Library (GMP) and GNU MPFR
- Prebuilt headers & static archives: `third_party/gmp-mpfr/arm64-v8a`
- Cross-compile script: `scripts/build-android-gmp-mpfr.sh`
- License files: `third_party/gmp-mpfr/licenses/GMP-COPYING.LESSERv3`, `third_party/gmp-mpfr/licenses/GMP-COPYINGv2`, `third_party/gmp-mpfr/licenses/MPFR-COPYING.LESSER`
