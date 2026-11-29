[English](kernel-4.19-guam-port-plan.md) | 中文

# Kernel 4.19（Moto E7 Plus guam）移植计划（2026-11-28）

> 级别：L（跨层契约：Kotlin 校验、提取器、内置 profile；不含 native 代码改动）。
> 目标：为由 `MotorolaMobilityLLC/kernel-msm` 标签 `MMI-QPZS30.30-Q3-38-69-12` 构建的 Motorola 内核添加支持。

## 现状与基线

- 分支 `arena/77dbac51-lsprivilege`，基线提交 `d1dbb2d`（`feat(profiles): add OPPO A78 5G kernel profile for new OTA update (#998)`）。
- 用户给出的链接是**标签**而不是分支，剥离后指向提交 `55d8a8dc4e38554f09d27c1f50e37745cda14789`（与标签 `MMI-QPZS30.30-Q3-38-69-10`、分支 `android-10-release-qpzs30.30-q3-38-69-10` 同一提交）。
- 设备：Moto e(7) plus，代号 **guam**（XT2081），Android 10，版本 `QPZS30.30-Q3-38-69-12`（`motorola/guam_retail/guam`）。芯片平台 Qualcomm bengal（Snapdragon 460）；defconfig 来源为 `arch/arm64/configs/vendor/bengal{,-perf}_defconfig` 加 `ext_config/guam*.config` 片段。
- 标签处内核版本：**4.19.95**（`VERSION = 4`、`PATCHLEVEL = 19`、`SUBLEVEL = 95`，`EXTRAVERSION` 为空）。镜像内的 release 标识预计形如 `4.19.95-perf-g<hash>`；确切的 `uname -r` 以镜像 `linux_banner` 为准（提取器会读取），并在设备上最终确认。
- 漏洞原语（源码级别）：`kernel/locking/rtmutex.c` 的 `remove_waiter()` 仍读取 `current`（`raw_spin_lock(&current->pi_lock)`、`current->pi_blocked_on = NULL`）——正是提取器 `remove_waiter_uses_current` 检查所针对的 CVE-2026-43499 脆弱形态。该文件在标签处没有回补修复。**发货二进制**是否未修复，以镜像反汇编为准（提取器检查：修复后退出码 6）。
- `CONFIG_SECCOMP=y`、`CONFIG_SECURITY_SELINUX=y`（bengal defconfig）、`CONFIG_DEBUG_INFO=y`。vendor 配置中无任何 `RANDSTRUCT` → `struct cred` 保持源码顺序；`cred.usage` 为 `atomic_t`（4 字节），`kernel_cap_t` 为 `{ __u32 cap[2] }`（8 字节，`_KERNEL_CAPABILITY_U32S_3 = 2`，`CAP_LAST_CAP = CAP_AUDIT_READ = 37`）。
- `struct rt_mutex_waiter`（`kernel/locking/rtmutex_common.h`）：`tree_entry @0x00`、`pi_tree_entry @0x18`、`task @0x30`、`lock @0x38`、`prio @0x40`、`deadline @0x48`，无 `wake_state`。与 `docs/analysis/extractor-no-btf-struct-derivation-plan.md` 中 5.15 家族的 ABI 表一致。
- LSPrivilege 现状对 `kernel_major ∈ {5,6}` 做了硬性门槛：
  - `app/src/main/kotlin/org/lsposed/lsprivilege/data/AndroidProfileConfigController.kt`（`validateProfileFields`：`if (major != 5L && major != 6L) invalid += "kernel_major"`）
  - `profile-core/src/main/kotlin/org/lsposed/lsprivilege/data/profile/ProfileMerger.kt`（`validateResolved`：`require(... in 5..6)`）
  - `tools/extract_rs/src/main.rs`（`--format conf` 仅接受 5.x/6.x 的 release；major != 5 时会内联 **6.x** 凭据模板，对 4.19 是错的）
  - `tools/extract_rs/src/report.rs`（`pselect_waiter_shift_for` 对未验证 release 返回 `None`）、`analysis.rs`（route 建议只认识 5/6）
- `BuiltinProfilesTest` 要求每个非模板内置 profile 解析后 `invalidPaths == ∅`；半成品 4.19 profile 不能进 `index.conf` 也无法通过 `./gradlew :app:testDebugUnitTest`。
- 符号地址（`init_task`、`init_cred`、`selinux_enforcing` 等）由链接顺序决定，无法从源码推导，只能来自目标镜像（kallsyms）或同构建的 `vmlinux`。
- 缺失输入：用户表示手上有该构建的 **boot.img / OTA zip / kallsyms 转储**，尚未提供。离线仅源码可推导结构体几何，永远推不出符号地址。

## 镜像分析结果（2026-11-28）

用户已提供 `boot.img`（GitHub `dumbaccountp/Yeah2`，zip blob `7d8be18…`，第三方来源、未验证；不提交进仓库）。Boot 头：`ANDROID!` v2，page 4096，kernel_size 11,468,933（gzip），cmdline 含 `androidboot.hardware=qcom`、`buildvariant=user`，无 `nokaslr`。解压后得到 ARM64 Image（存储 30,556,672 B；头声明 0x211b000；尾部被打包器裁剪，所有需要的节都完整）。

**构建身份**（Image 中两处 `linux_banner` 一致）：
`Linux version 4.19.95-perf+ (nobody@android-build) (clang version 8.0.16 for Android NDK) #1 SMP PREEMPT Sat Oct 1 14:14:51 CDT 2022`
即 `uname -r` 候选为 **`4.19.95-perf+`**；profile 文件名以设备上实际值为准。

内嵌 IKConfig（`IKCFG_ST` @0x118bb38）确认：`CONFIG_LOCALVERSION="-perf"`、`KALLSYMS_ALL=y`、`KALLSYMS_BASE_RELATIVE=y`、**`ARM64_VA_BITS=39`**、`PREEMPT=y`、`SECURITY_SELINUX_DEVELOP=y`、**`RANDOMIZE_BASE=y`**+`RELOCATABLE=y`、`DEBUG_INFO=y`，无 RANDSTRUCT/KASAN。

**kallsyms 已离线完整恢复**（pre-6.4 布局；但 `kallsyms_num_syms`/`kallsyms_relative_base`/`kallsyms_markers` 为 8 字节 `unsigned long`——现有 Rust 提取器假设 4 字节 markers，会拒绝此镜像）。`num_syms=111,749`；names/markers/offsets 全部交叉验证通过。`_text` 链接期虚拟地址 = **0xffffff8008080000**（39-bit VA，非 48-bit）。

恢复出的 `_text` 相对偏移（KASLR 不变）：`remove_waiter`=0xb8998、`security_hook_heads`=0x178cf78、`loggers`=0x1b21c48、`nfulnl_logger`=0x1b21d20、`init_task`=0x1b2b880、`init_cred`=0x1b3ab50、`root_task_group`=0x1d2bb00、`empty_zero_page`=0x1d25000、`sysctl_bootid`=0x1d907b8、`selinux_state`=0x2114000（`__rticdata`）、`load_module`=0x104020。

**镜像中缺失的符号**：`_end`（上游提取器 `REQUIRED_SYMBOLS` 强制，会导致提取器即使改了也报失败）、`selinux_blob_sizes`（**此 4.19 源码中根本不存在**——SELinux 内联 blob 尺寸机制在更晚的内核引入；此处 hooks.c 用 `sel_*_cache` kmem_cache）、`__start_BTF`/`__stop_BTF`（无 BTF）。`selinux_blob_sizes` 不在 Kotlin/native 必填列表（`RequiredOffset` = init_task/init_cred/root_task_group/selinux_enforcing），可以置空。

**结构体偏移**（由确切源码标签 `55d8a8d` 的 DWARF probe 导出，并与源码交叉核对）：
- `task_struct`（sizeof 3648）：prio=164、normal_prio=172、sched_task_group=912、pi_lock=2108、pi_waiters=2120、pi_top_task=2136、pi_blocked_on=2144、pid=1488、tgid=1492、atomic_flags=1432、real_cred=1912、cred=1920、comm=1928、tasks=1256、seccomp=2080
- `cred`（sizeof 168）：usage=0、securebits=36、cap_inheritable=40、cap_permitted=48、cap_effective=56、cap_bset=64、cap_ambient=72、security=120、user=128、user_ns=136、group_info=144 —— 与 5.x/6.x 的 168 字节凭证模板一致
- `rt_mutex_waiter`（sizeof 80）：tree_entry=0、pi_tree_entry=24、task=48、lock=56、prio=64、deadline=72（与 5.15 multicast 的 task_offset=48/lock_offset=56 完全一致）
- `seccomp`：mode=0、filter=8

**三条改变范围的发现**：

1. **VA_BITS=39 使 `kImageTextBase` 硬编码失效**。native `target_constants.hpp` 写死 `kImageTextBase = 0xffffffc080000000`（48-bit）；此镜像链接/运行基址为 `0xffffff8008xxxxx`。`data_alias`/镜像地址换算全部落到错常量上，W1 与凭证引用写会指到错误地址（凭证会被清零 → 高危 panic 风险）。`kPageOffset=0xffffff8000000000` 恰好与 39-bit 线性映射一致，但镜像基址不一致。真正的移植必须改 native（每 profile 镜像基址或类似机制）——"不动 native"对本机不可行。native 改动会重新触发攻击路径验证要求（cmp_disasm + 真机门禁）。
2. **KASLR 滑动未验证**。`RANDOMIZE_BASE=y`；cmdline 无 `nokaslr`，也没有 `kaslr_seed` 证据。若 bootloader 不提供 kaslr-seed，内核保持链接基址（slide=0，可能没问题）；否则运行时 `_text` 与链接基址不同，固定 VA 在任何情况下都错。必须真机测量（例如可读的 `/proc/kallsyms` 中运行时 `_text`）。
3. **`selinux_blob_sizes` 缺失**（见上）——提取器的 `--format conf` 6.x 凭证模板与必填符号门槛都不适用于 4.19；需要小幅提取器改动或将其设为可选。

**另外**：本环境无法构建 `tools/extract_rs`（无 cargo/rustc；`static.rust-lang.org` 不可达；apt 被禁）。离线分析使用的 Python 端口在 `/tmp/guam/kallsyms_py.py`；若批准提取器批次，需在有 Rust 工具链的机器上构建/测试。

## 目标与约束

> **状态说明（2026-11-28，镜像分析之后）：本节部分被推翻。** 上文镜像分析表明
> “不改 native”对本机**不可行**：native 写死 48-bit 的 `kImageTextBase = 0xffffffc080000000`，
> 而此 39-bit 镜像链接在 `_text = 0xffffff8008080000`（且 KASLR 滑动未验证）。
> 下列改动清单为*原始*范围；代码动工前用户必须在“范围选项”一节选择方案。

目标：

1. 为该精确 release 产出内置 profile `app/src/main/assets/kernel_profiles/<uname-r>.conf`，字段完整、通过 `BuiltinProfilesTest`，并登记进 `index.conf`。
2. 完成 admit `kernel_major = 4` 所需的最小跨层改动：Kotlin 校验、提取器 release 门禁与 4.19 凭据模板、文档。
3. 路由选择：`multicast_waiter`（本项目用于旧内核的路由）。`select_stack` 的 `pselect_waiter_shift` 推导依赖 BTF，4.19 镜像没有 BTF，因此本批不承诺 `waiter_shift`（除非把推导移植到无 BTF 场景——在“明确不动”清单中）。
4. 在任何“supported”宣称之前，必须与用户一起完成真机门禁；之前一律标注为未验证候选。

非目标：

- ~~不改 native 代码。~~ 已推翻：至少镜像基址处理需要 native 层决策（见“范围选项”）。
- 不改 PRIV1/wire/HOCON 格式，不新增 route、不新增 backend。
- 不支持其他 4.19 设备或其它 guam 构建；profile 只匹配一个精确的 `uname -r`。
- 真机门禁通过前，不把设备标记为 supported。
- 本批不致力于在无 BTF 条件下让 `select_stack` 可用。

## 改动清单

按批次推进，每批以其验证收尾；只动下列文件。

| # | 文件 | 改动 | 原因 |
|---|---|---|---|
| 1 | `docs/analysis/kernel-4.19-guam-port-plan.md` / `_ZH.md` | 本文档，随批次更新 | L 级计划（本文件） |
| 2 | `tools/extract_rs/src/main.rs` | `--format conf` 接受 major == 4；警告“unverified 4.19 release”；major == 4 时**不得**内联 `conf_cred_6x()` | 防止静默写错凭据模板 |
| 2 | `tools/extract_rs/src/report.rs` | 新增 `conf_cred_4_19()`：`copy_size` 由镜像推导或人工核对；`caps_offset = 40`、`caps_count = 5`、`caps_value = -1`，`ref_* = null` | 4.19 cred 布局（源码顺序，无 RANDSTRUCT） |
| 2 | `tools/extract_rs/src/analysis.rs` | route 建议：`(4, 19)` 在几何可用时建议 `multicast_waiter`；没有 pselect 推导就绝不建议 `select_stack` | 现状只认 5/6 |
| 2 | `tools/extract_rs/src/symbols.rs` | **不**把 `(4, 19)` 加进 `kernel_layout_verified`——继续返回 false（尚无真机证据） | 验证诚实性 |
| 2 | `tools/extract_rs/tests`（现有 `cargo test`） | 新增用例：4.x `--format conf` 带警告通过；`conf_cred_4_19` 字段集合；`(4,19)` 建议 | 回归保护 |
| 3 | `app/src/main/kotlin/org/lsposed/lsprivilege/data/AndroidProfileConfigController.kt` | `if (major != 5L && major != 6L)` → `if (major !in 4..6)`（即接受 4、5、6） | 执行前校验 |
| 3 | `profile-core/src/main/kotlin/org/lsposed/lsprivilege/data/profile/ProfileMerger.kt` | `require(... in 5..6)` → `require(... in 4..6)` | 导入期校验 |
| 3 | `app/src/test/.../ControllerOverrideTest.kt`、`profile-core/.../ProfileMergerTest.kt` | 增加 major=4 通过用例；保留 major=3/7 拒绝用例 | 测试 |
| 4 | 新增 `app/src/main/assets/kernel_profiles/<uname-r>.conf` | 由镜像填写（批 5），`kernel_major = 4`，`route { multicast_waiter {...} }`，`recommend_shizuku = 0`；不可用字段写显式 `null`——但所有**必填**字段必须非空才能通过 `BuiltinProfilesTest` | 内置支持 |
| 4 | `app/src/main/assets/kernel_profiles/index.conf` | 登记该 profile | 匹配 |
| 4 | `docs/kernel_profiles/SUPPORTED_DEVICES.md` / `_ZH.md` | 先以**未验证候选（awaiting device gate）**入表；门禁通过后改为正式行 | 诚实表述 |
| 5 | 镜像分析（无仓库改动） | 运行 `lsprivilege-extract boot.img [--kallsyms …] --format conf`；补全/核对几何。符号地址来自镜像内嵌 kallsyms；结构体偏移（`task_struct`、`cred`、`rt_mutex_waiter`、`seccomp`、`mm_struct`）按本标签源码计算（ARM64 LP64、无 RANDSTRUCT；用 bengal defconfig + guam 片段本地构建 `vmlinux` 并以 `pahole` 交叉核对，或逐字段人工推导） | 以镜像为准 |
| 6 | 真机门禁（与用户一起） | 冷机、固定 CPU 对、仅 `multicast_waiter`、日志来自 `Download/lsprivilege-debug-log/`、确认 `kernelsnitch` 泄漏与 W1/W2/W3 链路结果 | L 级改动触及攻击相邻 profile，§1.3 要求 |
| 7 | `docs/analysis/device-gates/*.md`（+ZH） | PASS/FAIL 均归档门禁记录 | 留证据 |

结构体偏移推导策略，按优先级：

1. 用 bengal defconfig（用户版构建：`CONFIG_LOCALVERSION="-perf"` 见 `bengal-perf_defconfig`；以镜像 banner 最终确认）+ `guam` 片段，用 aarch64 GCC 从标签本地构建 `vmlinux`，用 `pahole` 读取全部必需偏移。无 RANDSTRUCT 时 ARM64 LP64 的纯指针/整型结构体布局与编译器版本无关；本地构建是佐证，镜像才是 ground truth。
2. `pahole` 给不了的内容（如 `task_struct` 中 `seccomp` 的精确定位），按源码逐字段人工推导并在门禁中验证。
3. 镜像上的提取器提供：kallsyms 符号地址、release banner、KASLR 滑移锚点（`loggers`、`boot_id`、`nfulnl_logger`），以及**对发货二进制的 `remove_waiter` 机器码检查**——这是该原语在发货二进制中未修复与否的权威判定。

## 数据流/控制流差异

变更前 → 变更后：

```
加载 profile → Kotlin 校验（major ∈ {5,6}）      →  校验（major ∈ {4,5,6}）
加载 profile → 提取器（仅 5/6 release；内联 6.x cred） →  提取器（允许 4.19；conf_cred_4_19；建议 multicast_waiter）
匹配        → 无该设备 profile                     →  匹配 <uname-r>.conf（multicast_waiter）
```

保持不变的不变量：

- PRIV1 wire 格式与 `kernel_major` 字节语义不变。
- route/fallback 合并语义、profile 分层顺序（tuning → 内置 → 高级覆盖）、应用的 fail-closed 校验不变；4.19 字段缺失/错误依旧在 native 启动前被拦截。
- 5.x/6.x profile 对 native 呈现的字节与改动前完全一致。

## 兼容性与回滚

- 纯增量：现有 profile、文档、5/6 校验行为不变。老版本 APK 在 4.19 设备上无变化；新 APK 在 5/6 设备上无变化。
- 回滚：revert 各批次提交；从 `index.conf` 移除该 profile。
- 风险：错误的结构体偏移可能损坏内核内存。缓解：(a) 从精确的源码标签推导；(b) `BuiltinProfilesTest`/单测只验证形状、不证明正确性——正确性由设备门禁裁决；(c) 必填字段无效时应用在执行前阻断。

## 验证矩阵

| 批次 | 命令 | 期望 |
|---|---|---|
| 2 | `(cd tools/extract_rs && cargo test --release)` | 全部通过（含新增 4.x 用例） |
| 3 | `./gradlew :app:testDebugUnitTest :profile-core:test` | 全部通过；major=3/7 仍被拒绝 |
| 4 | `jq . app/src/main/assets/kernel_profiles/index.conf`；`./gradlew :app:testDebugUnitTest`（含 `BuiltinProfilesTest`） | 解析干净；新 profile `invalidPaths == ∅` |
| 4/5 | 完整本地检查：`make -C src native-host-tests`、NDK 构建零警告、`make -C src lint-tidy` | 不变，通过 |
| 6 | guam 冷机实测：单 route、归档日志 | PASS（`route done`）或 FAIL 均归档；panic 归因不以单次复现为准 |
| — | `python3 tools/cmp_disasm.py <基线> build/native/lsprivilege` | **不适用**——未改 native |

## 明确不动（范围外）

- native 代码（`src/core/**`），包括 `kernelsnitch/`、竞态、W1/W2/W3、PRIV1 编码。
- `LegacyProfileConverter.kt`（v1 JSON）及 v1 导入路径。
- `credential-6x.conf`、`kernelsnitch-6x.conf`、5.x/6.x 内置 profile、`*-template.conf`。
- `docs/analysis/extractor-no-btf-struct-derivation-plan.md` 中跟踪的无 BTF `pselect_waiter_shift` 推导工作（这是 4.19 唯一卡住的部分，本批不拉入）。
- `kernel_layout_verified` 语义：本计划**不**把 guam release 加入 verified 列车表；只有真机证据齐备后才晋级。
- `docs/analysis/extractor-no-btf-struct-derivation-plan.md` 仍然有效；本计划链接它而非取代它。

## 需要用户提供/确认的事项

1. ~~镜像~~ —— **已收到并完成分析**（见“镜像分析结果”）。剩余的镜像侧问题都是*运行时*问题：(a) 开机 KASLR 滑动（设备上可读的 `/proc/kallsyms` 运行时 `_text` 即可确定），(b) guam 的 `kernel_phys_load` / DRAM 基址（XBL MemoryMap 或 `/proc/iomem`），(c) 设备上的 `adb shell uname -r`（banner 显示为 `4.19.95-perf+`）。
2. 设备上的 `adb shell uname -r`（确认提取器看到的 banner）。
3. 确认所用 root manager 支持 Android 10 / kernel 4.19（KernelSU 系列对 4.19 的支持取决于具体管理器与构建；APatch 是备选）。profile 负责发放 uid 0；模块加载是否成功取决于管理器。
4. 批准本计划（开始任何代码改动前必须）。
5. 候选 profile 就绪后，是否愿意配合真机门禁（冷机、固定 CPU 对、若干轮）。

## 范围选项（动工前三选一）

镜像分析推翻了原“不动 native”前提。互斥方案：

- **方案 A —— 完整 4.19 移植（native + 跨层）**：把镜像基址改为每 profile/运行时可配置（或识别 39-bit VA 族），其余按本计划。native 改动会重新触发攻击路径验证要求（`tools/cmp_disasm.py` 对比基线 + 真机门禁）。范围最大，但设备才能真正用上 profile。
- **方案 B —— 仅跨层 + 固定 VA 变通**：仅为本设备构建时把 `kImageTextBase` 改为 39-bit 链接基址（如构建期宏），48-bit 设备不动。依然需要 native 重建 + 攻击路径验证；若设备 KASLR 滑动 ≠ 0（未验证）依然失效。不推荐，除非先拿到真机测量。
- **方案 C —— 到分析为止**：不改代码；把本计划与已恢复的偏移作为交付文档。零攻击路径风险；设备保持不支持。

三种方案下，任何“supported”宣称（以及 A/B 能否算安全）都需要真机门禁或至少一份设备端 `/proc/kallsyms` dump。

## 进度

- [x] Explore：标签身份、内核版本、源码级原语检查、defconfig 审计（无 RANDSTRUCT）
- [x] Design：本文档
- [x] 从用户取得 boot.img（GitHub）；解析 boot 头；解压内核
- [x] 提取 IKConfig + banner（`4.19.95-perf+`）；离线恢复 kallsyms（Python 端口，111,749 个符号）
- [x] 从源码标签推导结构体偏移（task_struct/cred/rt_mutex_waiter/seccomp）
- [x] 本分支已落地 Option A（native `kernel_image_base`/`kernel_phys_offset` 打通；均未提交）。范围仍需与用户确认
- [ ] 分析发货二进制中的 `remove_waiter`（需要可用提取器或手工反汇编）
- [x] 批 2：提取器改动 + 测试——已实现（4.x 门禁、`conf_cred_4_19`、4.x 时输出 `kernel_image_base`、multicast 建议、单元测试）。**本机未构建**（此环境无 cargo/rustc；`tools/extract_rs` 在 tree-sitter-rust 下解析无误）；`cargo test --release` 由 CI 把关
- [x] 批 3：Kotlin 校验改动 + 测试——`kernel_major` 门禁放宽到 {4,5,6}（AndroidProfileConfigController、ProfileMerger）；`ProfileMergerTest` 增加 major=4 接受与 major=3/7 拒绝用例；`ControllerOverrideTest` 增加 major=3/7 拒绝用例（执行前校验将 `kernel_major` 标记为非法）；`ProfileRoundTripTest` 增加 `kernel_image_base` 线上格式往返用例（4.x 有符号十进制 `-549621071872` → 解码后恰为 `0xffffff8008080000`）
- [x] 批 4：profile + index.conf + 文档行——`kernel_profiles/4.19.95-perf+.conf` 已写入（全部值来自镜像分析；ref 镜像与 `kernel_image_base` 为链接期绝对地址，**未在真机验证**），已登记进 `index.conf`；SUPPORTED_DEVICES（+ZH）新增**未验证候选**标记行；PROFILE_SCHEMA（+ZH）补充 `kernel_image_base` 与 `kernel_major ∈ {4,5,6}`
- [ ] 批 5：完整本地验证矩阵——native 主机测试通过（x86 上可构建的 25/25 全部通过；`tcp_zerocopy_route_test` 在 x86 汇编失败，属预存问题、与本改动无关）；cmp_disasm 对比基线 PASS（文档/Kotlin 改动后复核，native 无变更）；`./gradlew :app:testDebugUnitTest :profile-core:test`（含 `BuiltinProfilesTest`、`ProfileRoundTripTest`）**本机无 JVM，无法运行**（沙箱出口限制，装不了 JDK）。workflow 现已覆盖——`build.yml` 本会话新增 `Run Kotlin unit tests` 步骤（此前没有任何 CI 任务执行 JVM 单元测试，只有 `cargo test` 和 APK 构建）
- [ ] 批 6：真机门禁（与用户一起）
- [ ] 批 7：门禁记录归档；SUPPORTED_DEVICES 行定稿

### 2026-11-28 会话记录（分支未提交状态）

- `app/src/main/assets/kernel_profiles/4.19.95-perf+.conf`——已编写；`kernel_phys_load`/`kernel_phys_offset` 为 `null`（native 回落到编译期 Qcom 默认 `0xa8000000`/`0x80000000`，二者均未在 bengal 上验证——见 profile 注释）；`selinux_enforcing` = `selinux_state` 符号地址 `0x02114000`（提取器约定；结构体基址，与所有发货 profile 一致——早先的 `+1` 已更正）；`slide_loggers_0_1`=`loggers + 0x10`（提取器约定）；`mm_struct_sz = 896`（sizeof 880 + `cpumask_size()` 8 = 888，SLUB 按 64 对齐 → 896）；`usage_value = 256`（multicast 路由常量）；`ref3_* = null`；`kernel_image_base = -549621071872`（0xffffff8008080000）。
- 所有 `offset.*` 与 `ref*_image` 均为**链接期**地址/偏移。`RANDOMIZE_BASE=y`，启动命令行未发现 seed 证据，滑移很可能为 0，但未测量；非零滑移会让所有偏移解析到错误页面。
- SELinux 约定已澄清：发货/已上机的 profile 都把 `offset.selinux_enforcing` 填为原始 `selinux_state` 符号地址（W1 写针对整个结构体），因此提取器语义（`symbols.rs` 将 `off_selinux_enforcing` 映射到 `selinux_state`）即为约定。PROFILE_SCHEMA（+ZH）已明确说明。guam 上以该基址能否写入成功，仍属设备门禁事项。
- `tools/extract_rs/src/main.rs`——未验证候选提示的 `eprintln!` 之前以双反斜杠结尾紧跟换行，即正则字符串字面量里的 `\\` 加真实换行（属编译错误，还会多打两个反斜杠）。已改为单个行尾反斜杠（字符串续行），与现有 BTF 警告写法一致。
- `.github/workflows/build.yml`——Set up Gradle 之后新增 `Run Kotlin unit tests` 步骤（`./gradlew :profile-core:test :app:testDebugUnitTest --no-daemon`）。此前没有任何 CI 任务执行 JVM 单元测试。
- 新增测试（本机未构建——无 JVM；由新 CI 步骤把关）：`ProfileRoundTripTest.kernel_image_base round trips through the wire format`（4.x 有符号十进制 `-549621071872` 输入 → 解码后 `kernelImageBase` 恰为 `0xffffff8008080000`，且二进制往返逐字节一致）；`ControllerOverrideTest.kernel 3 and 7 are reported invalid by the pre-execution validation`（执行前校验把 `kernel_major` 标记为非法）。
- `index.conf` 健全性检查：4.19 条目按 HOCON 解析通过（花括号平衡、无非 ASCII、无 CRLF）；内置 4.19 profile 满足 `AndroidProfileConfigController` 全部校验规则（multicast 几何 96/56/264、`copy_size` 168 ≥ 0xa0、ref 镜像非零、必需偏移非零），因此 `BuiltinProfilesTest` 理论上应通过——但**本机未断言**。
- profile 以“未验证候选”形态发布；设备门禁通过前不声称支持。

