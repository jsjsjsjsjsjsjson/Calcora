# Calcora

一款运行于 Android 的科学计算器与计算机代数系统（CAS），基于 [Giac/Xcas](https://www-fourier.ujf-grenoble.fr/~parisse/giac.html) 引擎。

[English](README.md)

## 功能

- **2D 自然数学排版** — 结构化公式输入（分式、根式、幂、积分、极限、求和、矩阵等）与基于 AST 的 2D 公式渲染
- **符号代数** — 化简、展开、因式分解、方程求解、极限、微分、积分等
- **分步求解过程** — 基于 Giac 内置 FlowCE `steps.cc` 引擎与原生 `step_infolevel` 回退按需推导，支持 2D 数学公式展示及中英文步骤说明
- **任意精度算术** — 基于 GMP 6.3.0 与 MPFR 4.2.2 的精确分数、大整数与高精度浮点运算
- **2D / 3D 绘图** — 支持双指缩放、拖动平移、追踪与 3D 旋转的交互式绘图
- **会话与变量工作台** — 多工作区管理（新建、分叉、重命名、删除、重置）、`.xcas` 会话导入/导出与变量查看/编辑
- **数据导入与导出** — 支持以 CSV、TSV、JSON、WAV 音频及原始二进制格式导入导出列表与矩阵
- **完整帮助系统** — 可搜索的离线 Giac 函数参考，含完整中英文描述（`aide_cas`）、相关命令与示例
- **智能补全** — 输入时提供函数名建议与语法高亮
- **自适应 Material You 界面** — Monet 动态取色（Android 12+），支持竖屏 `NavigationBar` 与横屏 `NavigationRail` 自适应布局
- **国际化** — 中英文界面，Giac 后端语言支持

## 界面

| 计算 | 帮助 | 历史 | 设置 |
|------|------|------|------|
| 2D 公式编辑、模式切换（自动/精确/近似/原始）、变量与会话工作台、分步过程查看与绘图查看 | 可搜索的离线函数参考，含描述、相关命令与示例 | 计算历史记录，支持重新载入、绘图、查看步骤与清空 | 语言、主题、默认模式、角度单位、精度、编辑器开关、历史上限、重置会话与检查更新 |

## 构建

### 环境要求

- Android Studio（最新稳定版）
- Android NDK 30.0+（`app/build.gradle.kts` 中配置为 `30.0.14904198`）
- CMake 4.1.2+
- Kotlin 2.2+
- JDK 17+

### 步骤

```bash
git clone git@github.com:jsjsjsjsjsjsjson/Calcora.git
cd Calcora
./gradlew assembleDebug    # Debug 构建（native -O2）
./gradlew assembleRelease  # Release 构建（native -O3 -ffast-math -fno-finite-math-only，已混淆裁剪）
```

项目仅构建 Android `arm64-v8a`（`minSdk 29`、`targetSdk 35`、`compileSdk 36`）。`giac-2.1.0/` 下内置了 [Giac 2.1.0](https://www-fourier.ujf-grenoble.fr/~parisse/giac.html)（含 FlowCE `steps.cc`）源码子集，并链接 `third_party/gmp-mpfr/arm64-v8a` 下的 GMP 6.3.0 与 MPFR 4.2.2 预编译静态库，统一通过 `app/src/main/cpp/CMakeLists.txt` 构建。

如需重新交叉编译 Android `arm64-v8a` 静态库：

```bash
./scripts/build-android-gmp-mpfr.sh
```

## 许可证

本项目原始代码基于 MIT License 授权。

- Giac/Xcas 及内置的 FlowCE `steps.cc` © Bernard Parisse 及贡献者，基于 GPLv3 授权，详见 `giac-2.1.0/COPYING`。
- GMP 6.3.0 与 MPFR 4.2.2 基于 LGPLv3 授权（GMP 同时提供 GPLv2+ 选项），详见 `third_party/gmp-mpfr/licenses/`。

完整第三方声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

*by [libchara-dev](https://github.com/jsjsjsjsjsjsjson)*
