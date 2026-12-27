# Calcora

[简体中文](README_zh.md)

An Android scientific calculator and computer algebra system (CAS) powered by the [Giac/Xcas](https://www-fourier.ujf-grenoble.fr/~parisse/giac.html) engine.

## Features

- **2D Natural Math** — structured math input (fractions, roots, powers, integrals, limits, sums, matrices, etc.) and AST-based 2D formula rendering
- **Symbolic algebra** — simplification, expansion, factorization, equation solving, limits, differentiation, integration, and more
- **Step-by-step solutions** — on-demand derivations powered by Giac's bundled FlowCE `steps.cc` engine with native `step_infolevel` fallback, 2D-Math rendering, and English/Chinese step descriptions
- **Arbitrary-precision arithmetic** — exact fractions, big integers, and high-precision floating point powered by GMP 6.3.0 and MPFR 4.2.2
- **2D / 3D plotting** — interactive plots with pinch-to-zoom, drag-to-pan, trace, and 3D rotation
- **Sessions & variable workbench** — manage multiple workspaces (create, fork, rename, delete, reset), import/export `.xcas` sessions, and inspect or edit variables
- **Data import & export** — import and export lists and matrices in CSV, TSV, JSON, WAV audio, and raw binary formats
- **Comprehensive help system** — searchable offline reference for Giac functions with English and Chinese descriptions (`aide_cas`), related commands, and examples
- **Smart autocomplete** — function name suggestions and syntax highlighting while typing
- **Adaptive Material You UI** — Monet dynamic theming (Android 12+) and responsive portrait/landscape navigation (`NavigationBar` / `NavigationRail`)
- **i18n** — English and Chinese UI, with Giac backend language support

## Screens

| Calc | Help | History | Settings |
|------|------|---------|----------|
| 2D math editor, mode switching (`Auto`/`Exact`/`Approx`/`Raw`), variable & session sheets, step-by-step viewer, and plot viewer | Searchable offline function reference with descriptions, related commands, and examples | Calculation history with reuse, plot launch, step-by-step view, and clear controls | Language, theme, default mode, angle unit, precision, editor toggles, history limit, session reset, and update check |

## Build

### Requirements

- Android Studio (latest stable)
- Android NDK 30.0+ (configured as `30.0.14904198` in `app/build.gradle.kts`)
- CMake 4.1.2+
- Kotlin 2.2+
- JDK 17+

### Steps

```bash
git clone git@github.com:jsjsjsjsjsjsjson/Calcora.git
cd Calcora
./gradlew assembleDebug    # debug build (native -O2)
./gradlew assembleRelease  # release build (native -O3 -ffast-math -fno-finite-math-only, minified)
```

The project targets Android `arm64-v8a` only (`minSdk 29`, `targetSdk 35`, `compileSdk 36`). It bundles a subset of [Giac 2.1.0](https://www-fourier.ujf-grenoble.fr/~parisse/giac.html) (including FlowCE `steps.cc`) under `giac-2.1.0/` and links prebuilt static libraries for GMP 6.3.0 and MPFR 4.2.2 under `third_party/gmp-mpfr/arm64-v8a`, all wired through `app/src/main/cpp/CMakeLists.txt`.

To rebuild the prebuilt GMP/MPFR static archives for Android `arm64-v8a`:

```bash
./scripts/build-android-gmp-mpfr.sh
```

## License

This project's original code is licensed under the MIT License.

- Giac/Xcas and bundled FlowCE `steps.cc` are © Bernard Parisse and contributors, licensed under GPLv3. See `giac-2.1.0/COPYING`.
- GMP 6.3.0 and MPFR 4.2.2 are licensed under LGPLv3 (with GMP also offering GPLv2+). See `third_party/gmp-mpfr/licenses/`.

For full attribution details, see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

*by [libchara-dev](https://github.com/jsjsjsjsjsjsjson)*
