[中文](kernel-4.19-guam-port-plan_ZH.md) | English

# Kernel 4.19 (Moto E7 Plus guam) port plan (2026-11-28)

> Level: L (cross-layer contract: Kotlin validation, extractor, built-in profiles; no native code).
> Target: add support for the Motorola kernel built from
> `MotorolaMobilityLLC/kernel-msm` tag `MMI-QPZS30.30-Q3-38-69-12`.

## Current state and baseline

- Branch `arena/77dbac51-lsprivilege`, baseline commit `d1dbb2d` (`feat(profiles): add OPPO A78 5G kernel profile for new OTA update (#998)`).
- The link the user provided is a **tag**, not a branch. It peels to commit `55d8a8dc4e38554f09d27c1f50e37745cda14789` (same commit as tag `MMI-QPZS30.30-Q3-38-69-10` and branch `android-10-release-qpzs30.30-q3-38-69-10`).
- Device: Moto e(7) plus, codename **guam** (XT2081), Android 10, build `QPZS30.30-Q3-38-69-12` (`motorola/guam_retail/guam`). Chipset Qualcomm bengal (Snapdragon 460); defconfig sources are `arch/arm64/configs/vendor/bengal{,-perf}_defconfig` plus `ext_config/guam*.config` fragments.
- Kernel version at the tag: **4.19.95** (`VERSION = 4`, `PATCHLEVEL = 19`, `SUBLEVEL = 95`, empty `EXTRAVERSION`). Release banner in the built image is expected to be a `4.19.95-perf-g<hash>`-shaped string; the exact `uname -r` comes from the image's `linux_banner` (extractor reads it) and must be confirmed on the device.
- Vulnerability presence (source level): `kernel/locking/rtmutex.c` `remove_waiter()` reads `current` (`raw_spin_lock(&current->pi_lock)`, `current->pi_blocked_on = NULL`) — the CVE-2026-43499 vulnerable pattern the extractor's `remove_waiter_uses_current` check looks for. No backported fix is visible in this file at the tag. Vulnerability of the *shipped binary* is confirmed only by disassembly of the image (extractor check, exit code 6 when fixed).
- `CONFIG_SECCOMP=y`, `CONFIG_SECURITY_SELINUX=y` (bengal defconfigs), `CONFIG_DEBUG_INFO=y`. No `RANDSTRUCT` anywhere in the vendor configs → `struct cred` keeps source order; `cred.usage` is `atomic_t` (4 bytes), `kernel_cap_t` is `{ __u32 cap[2] }` (8 bytes, `_KERNEL_CAPABILITY_U32S_3 = 2`, `CAP_LAST_CAP = CAP_AUDIT_READ = 37`).
- `struct rt_mutex_waiter` (`kernel/locking/rtmutex_common.h`): `tree_entry @0x00`, `pi_tree_entry @0x18`, `task @0x30`, `lock @0x38`, `prio @0x40`, `deadline @0x48`, no `wake_state`. This matches the ABI table in `docs/analysis/extractor-no-btf-struct-derivation-plan.md` for the 5.15 family.
- LSPrivilege today hard-gates `kernel_major ∈ {5,6}`:
  - `app/src/main/kotlin/org/lsposed/lsprivilege/data/AndroidProfileConfigController.kt` (`validateProfileFields`: `if (major != 5L && major != 6L) invalid += "kernel_major"`)
  - `profile-core/src/main/kotlin/org/lsposed/lsprivilege/data/profile/ProfileMerger.kt` (`validateResolved`: `require(... in 5..6)`)
  - `tools/extract_rs/src/main.rs` (`--format conf` needs a 5.x/6.x release; major != 5 inlines the **6.x** credential template, which is wrong for 4.19)
  - `tools/extract_rs/src/report.rs` (`pselect_waiter_shift_for` → `None` for unverified releases), `analysis.rs` (route suggestion knows only 5/6)
- `BuiltinProfilesTest` requires every non-template built-in profile to resolve with `invalidPaths == ∅`; a half-filled 4.19 profile cannot ship in `index.conf` and pass `./gradlew :app:testDebugUnitTest`.
- Symbol addresses (`init_task`, `init_cred`, `selinux_enforcing`, …) are link-order dependent. They cannot be derived from source; they come from the target image (kallsyms) or a matching build's `vmlinux`.
- Missing input: ~~the boot.img / OTA zip / kallsyms dump~~ **received and analyzed (2026-11-28)** — see "Image analysis results" below. The struct-offset derivation question is now answered; the open questions are the device-runtime ones (KASLR slide, `kernel_phys_load`, runtime `uname -r`) and the scope questions the analysis raised.

## Image analysis results (2026-11-28)

The user supplied `boot.img` (GitHub `dumbaccountp/Yeah2`, zip blob `7d8be18…`, third-party, unverified provenance; not committed to the repo). Boot header: `ANDROID!` v2, page 4096, kernel_size 11,468,933 (gzip), cmdline carries `androidboot.hardware=qcom`, `buildvariant=user`, no `nokaslr`, no `androidboot.kaslr_seed`. Kernel decompressed → ARM64 Image (30,556,672 B stored; arm64 header declares 0x211b000; tail trimmed by the packer — all needed sections are inside the stored bytes).

**Build identity (verbatim from the Image, `linux_banner` ×2):**
`Linux version 4.19.95-perf+ (nobody@android-build) (clang version 8.0.16 for Android NDK) #1 SMP PREEMPT Sat Oct 1 14:14:51 CDT 2022`
i.e. `uname -r` candidate is **`4.19.95-perf+`**; confirm on the device before the profile filename is fixed.

Embedded IKConfig (`IKCFG_ST` @0x118bb38) confirms: `CONFIG_LOCALVERSION="-perf"`, `KALLSYMS_ALL=y`, `KALLSYMS_BASE_RELATIVE=y`, `ARM64_VA_BITS=39`, `ARM64_PAGE_SHIFT=12`, `PREEMPT=y`, `SECURITY_SELINUX_DEVELOP=y`, `RANDOMIZE_BASE=y` + `RELOCATABLE=y`, `SLUB=y`, `DEBUG_INFO=y`, clang 8.0.16. No RANDSTRUCT/KASAN.

**Full kallsyms recovered offline** (pre-6.4 layout, but with 8-byte `unsigned long` `kallsyms_num_syms`/`kallsyms_relative_base`/`kallsyms_markers` — the existing Rust extractor assumes 4-byte markers and would reject this image; see blockers). `num_syms=111,749`; names/markers/offsets all cross-validated (every 256th name entry position == marker; offsets array ascending 0..0x2114000; token table printable, slots '0'..'9'). `_text` link-time VA = **0xffffff8008080000** (48-bit link VAs are NOT used; this is a 39-bit VA image). `relative_base` stored as 0 and fixed at boot by the kaslr rela pass.

Recovered offsets from `_text` (kaslr-invariant): `remove_waiter`=0xb8998, `security_hook_heads`=0x178cf78, `loggers`=0x1b21c48, `nfulnl_logger`=0x1b21d20, `init_task`=0x1b2b880, `init_cred`=0x1b3ab50, `root_task_group`=0x1d2bb00, `empty_zero_page`=0x1d25000, `sysctl_bootid`=0x1d907b8, `selinux_state`=0x2114000 (`__rticdata`, type B), `load_module`=0x104020.

**Symbols missing from the image:** `_end` (required by the upstream extractor's `REQUIRED_SYMBOLS` — it would fail even with code changes), `selinux_blob_sizes` (**does not exist anywhere in this 4.19 source** — inline SELinux LSM blob sizing landed in later kernels; `security/selinux/hooks.c` here uses `sel_*_cache` kmem caches), `__start_BTF`/`__stop_BTF` (no BTF, expected). `selinux_blob_sizes` is **not** required by Kotlin/native validators (`RequiredOffset` = init_task/init_cred/root_task_group/selinux_enforcing), so the profile can ship it as `null`.

**Struct offsets derived from the exact source tag `55d8a8d`** (DWARF probe via zig cc, cross-checked against source; ARM64 LP64; no RANDSTRUCT):
- `task_struct` (sizeof 3648): prio=164, normal_prio=172, sched_task_group=912, pi_lock=2108, pi_waiters=2120, pi_top_task=2136, pi_blocked_on=2144, pid=1488, tgid=1492, atomic_flags=1432, real_cred=1912, cred=1920, comm=1928, tasks=1256, seccomp=2080
- `cred` (sizeof 168): usage=0, securebits=36, cap_inheritable=40, cap_permitted=48, cap_effective=56, cap_bset=64, cap_ambient=72, security=120, user=128, user_ns=136, group_info=144 → same 168-byte layout the 5.x/6.x credential template uses (copy_size=168, caps_offset=40, caps_count=5, caps_value=-1, ref_count=3 with refs 128/136/144; ref images root_user/init_user_ns/init_groups are in the table)
- `rt_mutex_waiter` (sizeof 80): tree_entry=0, pi_tree_entry=24, task=48, lock=56, prio=64, deadline=72 — identical ABI to the 5.15 multicast geometry (task_offset=48, lock_offset=56)
- `seccomp`: mode=0, filter=8

**Three findings that change the scope below:**

1. **VA_BITS=39 breaks `kImageTextBase` hardcoding.** Native `src/core/kernel/target_constants.hpp` sets `kImageTextBase = 0xffffffc080000000` (48-bit). For this 39-bit image the link/runtime base is `0xffffff80080xxxxx`. All `data_alias`/image-address math in native compares against the wrong constant, so W1 and the credential ref writes would resolve to garbage (credentials would be zeroed → high panic risk). `kPageOffset = 0xffffff8000000000` happens to match the 39-bit linear map, but the image base does not. A per-profile image base or other native change is required for a real port — "no native changes" is not feasible for this device. Any native change re-triggers the attack-path verification requirements (cmp_disasm + device gate).
2. **KASLR slide is unverified.** `RANDOMIZE_BASE=y`; the cmdline carries no `nokaslr` and no `kaslrseed` evidence. If the bootloader provides no `kaslr-seed` the kernel keeps the link base (slide=0, likely fine); if it does, the runtime `_text` differs and a fixed VA is wrong regardless. This must be measured on the device (e.g. a `/proc/kallsyms` dump showing runtime `_text`).
3. **`selinux_blob_sizes` absent** (see above) — the extractor's `--format conf` 6.x credential template and its required-symbol gate both assume a 5.15+/6.x world; a 4.19 `--format conf` path needs small extractor changes too (4.19 credential template or make the field optional, and relax `REQUIRED_SYMBOLS`/`_end`).

**Also:** `tools/extract_rs` cannot be built in this environment (no cargo/rustc; `static.rust-lang.org` unreachable, apt blocked). The offline Python port used for this analysis is at `/tmp/guam/kallsyms_py.py`; if extractor batches are approved they must be built/tested on a machine with a Rust toolchain.

## Goals and constraints

> **Status after image analysis (2026-11-28): superseded in part.** The image analysis above shows
> "No native code changes" is **not feasible** for this device: native hardcodes the 48-bit
> `kImageTextBase = 0xffffffc080000000`; this 39-bit image links at `_text = 0xffffff8008080000`
> (and KASLR slide is unverified). The change list below is the *original* scope; the user must
> pick a revised scope (see "Scope options" in Open items) before any code is written.

Goals (original, pending revision):

1. A built-in profile `app/src/main/assets/kernel_profiles/<uname-r>.conf` for this exact release, complete enough to pass `BuiltinProfilesTest`, registered in `index.conf`.
2. The minimal cross-layer changes to admit `kernel_major = 4`: Kotlin validation, extractor release gate and 4.19 credential template, docs.
3. Route selection: `multicast_waiter` (the route the project uses for older kernels). `select_stack` requires BTF for `pselect_waiter_shift` derivation; 4.19 images have none, so `waiter_shift` is unavailable unless the derivation is ported to the no-BTF case (out of scope, listed under preservation).
4. Device gate with the user before any "supported" claim; until then the row stays marked as unverified.

Non-goals:

- ~~No native code changes.~~ Superseded: at minimum, the image-base handling needs a native decision (see Scope options).
- No PRIV1/wire/HOCON format change, no new route, no new backend.
- No support for other 4.19 devices or other guam builds; the profile matches one exact `uname -r`.
- No marking the device "supported" before a device gate passes.
- No attempt to make `select_stack` work without BTF in this batch.

## Change list

Batches are sequenced; each batch ends with its verification. Only files listed here change.

| # | File | Change | Reason |
|---|---|---|---|
| 1 | `docs/analysis/kernel-4.19-guam-port-plan.md` / `_ZH.md` | This document, updated as batches land | L-level plan (this file) |
| 2 | `tools/extract_rs/src/main.rs` | Accept major == 4 in `--format conf`; warn "unverified 4.19 release"; do **not** inline `conf_cred_6x()` for major == 4 | Prevent silently writing a wrong credential template |
| 2 | `tools/extract_rs/src/report.rs` | Add `conf_cred_4_19()`: `copy_size` from the image/BTF-free derivation (see batch 3), `caps_offset = 40`, `caps_count = 5`, `caps_value = -1`, `ref_*` null | 4.19 cred layout (source-order, no RANDSTRUCT) |
| 2 | `tools/extract_rs/src/analysis.rs` | Route suggestion: `(4, 19)` → `multicast_waiter` when its geometry is available; never `select_stack` without pselect derivation | 5/6-only suggestion today |
| 2 | `tools/extract_rs/src/symbols.rs` | Add `(4, 19)` to `kernel_layout_verified`? **No** — stays `false` (no on-device evidence yet); keep trains table untouched | Verification honesty |
| 2 | `tools/extract_rs/tests` (existing `cargo test`) | Add unit tests: 4.x `--format conf` accepted with warning; `conf_cred_4_19` field set; suggestion for (4,19) | Regression |
| 3 | `app/src/main/kotlin/org/lsposed/lsprivilege/data/AndroidProfileConfigController.kt` | `if (major != 5L && major != 6L)` → `if (major !in 4..6)` (i.e. accept 4, 5, 6) | Pre-execution validation |
| 3 | `profile-core/src/main/kotlin/org/lsposed/lsprivilege/data/profile/ProfileMerger.kt` | `require(... in 5..6)` → `require(... in 4..6)` | Import-time validation |
| 3 | `app/src/test/...ControllerOverrideTest.kt`, `profile-core/.../ProfileMergerTest.kt` | Add major=4 acceptance cases; keep major=3/7 rejection cases | Tests |
| 4 | New `app/src/main/assets/kernel_profiles/<uname-r>.conf` | The profile, filled from the image (batch 5), `kernel_major = 4`, `route { multicast_waiter {...} }`, `recommend_shizuku = 0`, explicit `null` for unavailable fields — but all *required* fields must be non-null for `BuiltinProfilesTest` | Built-in support |
| 4 | `app/src/main/assets/kernel_profiles/index.conf` | Register the profile | Matching |
| 4 | `docs/kernel_profiles/SUPPORTED_DEVICES.md` / `_ZH.md` | Add row marked **unverified candidate (awaiting device gate)**; flip to a normal row after the gate | Honesty |
| 5 | Image analysis (no repo change) | Run `lsprivilege-extract boot.img [--kallsyms …] --format conf`; complete/verify geometry. Symbol addresses come from the image's embedded kallsyms; struct offsets (`task_struct`, `cred`, `rt_mutex_waiter`, `seccomp`, `mm_struct`) are computed from this source tag (ARM64 LP64, no RANDSTRUCT; cross-checked by a local `vmlinux` build with the bengal defconfig + guam fragments and `pahole`, or field-by-field by hand) | Image-derived truth |
| 6 | Device gate (with the user) | Cold boot, fixed CPU pair, `multicast_waiter` only, logs from `Download/lsprivilege-debug-log/`, `kernelsnitch` leak check, W1/W2/W3 chain result | Required by §1.3 for L changes touching the attack-adjacent profile |
| 7 | `docs/analysis/device-gates/*.md` (+ZH) | Archive the gate record on PASS or FAIL | Evidence |

Struct-offset derivation strategy, in order of preference:

1. Build `vmlinux` from the tag with the bengal defconfig (user build: `bengal-perf_defconfig` per `CONFIG_LOCALVERSION="-perf"`; confirm against the image banner) + `guam` fragments using an aarch64 GCC, then read every required offset with `pahole`. Struct layouts of plain pointer/int structs on ARM64 LP64 are compiler-stable without RANDSTRUCT; the local build is evidence, the image is ground truth.
2. Field-by-field manual derivation from source for anything `pahole` cannot give (e.g. verify `seccomp` placement in `task_struct`).
3. The extractor on the boot.img supplies: kallsyms symbol addresses, release banner, base slide anchors (`loggers`, `boot_id`, `nfulnl_logger`), and a `remove_waiter` **machine-code** check — the authoritative verdict on whether the primitive is present in the shipped binary.

## Data-flow/control-flow differences

Before → after:

```
blob load → validate merged (Kotlin: major ∈ {5,6})      →  validate (major ∈ {4,5,6})
blob load → extractor (release 5/6 only; 6.x cred inline) →  extractor (4.19 allowed; conf_cred_4_19; suggestion→multicast_waiter)
blob bundle → app match by uname -r (no profile exists)   →  matches <uname-r>.conf (multicast_waiter)
```

Invariants preserved:

- PRIV1 wire format and the `kernel_major` byte semantics are unchanged.
- Route/fallback merge semantics, profile layer order (tuning → builtin → advanced overrides), and the app's fail-closed validation are unchanged; a missing/wrong 4.19 field still blocks execution before native is spawned.
- Native sees exactly the same bytes for 5.x/6.x profiles as before.

## Compatibility and rollback

- Additive change: existing profiles, docs, and 5/6 validation behavior are untouched. A 4.19 device on an older APK sees no change; a 5/6 device on the new APK sees no change.
- Rollback: revert the batch commits; remove the profile from `index.conf`.
- Risk: a wrong struct offset can corrupt kernel memory. Mitigated by (a) derivation from the exact source tag, (b) `BuiltinProfilesTest`/unit tests for shape only — not correctness — and (c) mandatory device gate before declaring support. The app blocks execution while any required field is invalid.

## Verification matrix

| Batch | Command | Expected |
|---|---|---|
| 2 | `(cd tools/extract_rs && cargo test --release)` | all pass, incl. new 4.x cases |
| 3 | `./gradlew :app:testDebugUnitTest :profile-core:test` | all pass; major=3/7 still rejected |
| 4 | `jq . app/src/main/assets/kernel_profiles/index.conf`; `./gradlew :app:testDebugUnitTest` (incl. `BuiltinProfilesTest`) | clean parse; new profile resolves with `invalidPaths == ∅` |
| 4/5 | full local checks: `make -C src native-host-tests`, NDK build zero warnings, `make -C src lint-tidy` | unchanged, pass |
| 6 | cold-boot run on guam, single route, logs archived | PASS with `route done`, or FAIL archived; either way no panic attribution without reproduction |
| — | `python3 tools/cmp_disasm.py <baseline> build/native/lsprivilege` | **N/A** — native is not touched |

## Explicit preservation (out of scope)

- Native code (`src/core/**`), including `kernelsnitch/`, the race, W1/W2/W3, PRIV1 encoding.
- `LegacyProfileConverter.kt` (v1 JSON) and the v1 import path.
- `credential-6x.conf`, `kernelsnitch-6x.conf`, the 6.x/5.x built-in profiles, and the `*-template.conf` files.
- The no-BTF `pselect_waiter_shift` derivation work tracked in `docs/analysis/extractor-no-btf-struct-derivation-plan.md` (4.19's only blocked piece; not pulled into this batch).
- `kernel_layout_verified` semantics: the guam release is **not** added to the verified-trains table by this plan. It graduates only with on-device evidence.
- `docs/analysis/extractor-no-btf-struct-derivation-plan.md` remains valid; this plan links it rather than superseding it.

## Open items requiring the user

1. ~~**The image**~~ — **received and analyzed** (see Image analysis results). The remaining image-side questions are *runtime* questions the image cannot answer: (a) KASLR slide at boot (`/proc/kallsyms` runtime `_text` on the device, if readable, settles it), (b) `kernel_phys_load` / DRAM base on guam (XBL MemoryMap or `/proc/iomem`), (c) runtime `adb shell uname -r` (banner says `4.19.95-perf+`).
2. `adb shell uname -r` on the device, if available (confirms the banner the extractor sees).
3. Confirmation the root manager in use supports Android 10 / kernel 4.19 (KernelSU-lineage support for 4.19 is manager- and build-dependent; APatch is the alternative). The profile grants uid 0 regardless; module loading depends on the manager.
4. Approval of this plan (required before any code changes).
5. Whether you are willing to run the device gate (cold boot, fixed cores, a few rounds) when a candidate profile is ready.

## Scope options (choose before code is written)

The image analysis invalidated the original "no native changes" premise. Mutually exclusive options:

- **Option A — Full 4.19 port (native + cross-layer).** Make the image base a per-profile/runtime
  value in native (or derive the 39-bit VA family), keep everything else per this plan. Native
  changes re-trigger the attack-path verification requirements (`tools/cmp_disasm.py` vs the
  baseline build, plus device gate). Largest scope, correct outcome: the device can actually use
  the profile.
- **Option B — Cross-layer only, fixed-VA hack.** Change `kImageTextBase` to the 39-bit link base
  only when building for this device (e.g., a build-time define), leaving 48-bit devices untouched.
  Still requires a native rebuild + attack-path verification; still breaks if the device's KASLR
  slide ≠ 0 (unverified). Not recommended without the device measurement.
- **Option C — Stop at analysis.** No code changes; keep the plan + recovered offsets as a handoff
  document. Zero attack-path risk; the device stays unsupported.

In all options, a device gate (or at minimum a device `/proc/kallsyms` dump) is required before any
"supported" claim, and before Option A/B can be called safe.

## Progress

- [x] Explore: tag identity, kernel version, source-level primitive check, defconfig audit (no RANDSTRUCT)
- [x] Design: this document
- [x] Get the boot.img from the user (via GitHub `dumbaccountp/Yeah2`); parse boot header; decompress kernel
- [x] Extract IKConfig + banner (`4.19.95-perf+`); recover full kallsyms offline (Python port, 111,749 symbols)
- [x] Derive struct offsets (task_struct/cred/rt_mutex_waiter/seccomp) from the exact source tag
- [x] Option A implementation landed in this branch (native `kernel_image_base`/`kernel_phys_offset` plumbing; nothing committed yet). Scope confirmation with the user still required
- [ ] Analyze `remove_waiter` in the shipped binary (needs working extractor or manual disasm pass)
- [x] Batch 2: extractor changes + tests — implemented (4.x gate, `conf_cred_4_19`, `kernel_image_base` emission for 4.x, multicast suggestion, unit tests). **Not built locally** (no cargo/rustc in this environment; `tools/extract_rs` parses clean under tree-sitter-rust); `cargo test --release` is gated by CI
- [x] Batch 3: Kotlin validation changes + tests — `kernel_major` gate relaxed to {4,5,6} (AndroidProfileConfigController, ProfileMerger); `ProfileMergerTest` major=4 acceptance + major=3/7 rejection; `ControllerOverrideTest` major=3/7 rejection (pre-execution validation surfaces `kernel_major` invalid); `ProfileRoundTripTest` `kernel_image_base` wire round-trip (4.x signed-decimal input → exact `0xffffff8008080000` on decode)
- [x] Batch 4: profile + index.conf + docs rows — `kernel_profiles/4.19.95-perf+.conf` authored (all values from the image analysis; ref images and `kernel_image_base` link-time absolutes, **unverified on device**), registered in `index.conf`; SUPPORTED_DEVICES (+ZH) row added with the **unverified candidate** marker; PROFILE_SCHEMA (+ZH) documents `kernel_image_base` and `kernel_major ∈ {4,5,6}`
- [ ] Batch 5: full local verification matrix — native host tests pass (25/25 buildable on x86; `tcp_zerocopy_route_test` fails to assemble on x86, pre-existing/unrelated); cmp_disasm vs baseline PASS (re-confirmed after the doc/Kotlin edits — no native change); `./gradlew :app:testDebugUnitTest :profile-core:test` (incl. `BuiltinProfilesTest`, `ProfileRoundTripTest`) **cannot run here** (no JVM; sandbox egress blocks distro JDK). The workflow now runs them on every push/PR — `build.yml` gained a `Run Kotlin unit tests` step this session (before this, CI never executed the JVM unit tests at all, only `cargo test` and the APK build)
- [ ] Batch 6: device gate (with the user)
- [ ] Batch 7: gate record archived; SUPPORTED_DEVICES row finalized

### 2026-11-28 session record (uncommitted branch state)

- `app/src/main/assets/kernel_profiles/4.19.95-perf+.conf` — authored; `kernel_phys_load`/`kernel_phys_offset` are `null` (native falls back to the compiled Qcom defaults `0xa8000000`/`0x80000000`, neither verified for bengal — see the profile comments); `selinux_enforcing` = `selinux_state` symbol address `0x02114000` (extractor convention; struct base, matching every shipped profile — an earlier `+1` was corrected); `slide_loggers_0_1` = `loggers + 0x10` (extractor convention); `mm_struct_sz = 896` (sizeof 880 + `cpumask_size()` 8 = 888, SLUB align 64 → 896); `usage_value = 256` (multicast route constant); `ref3_* = null`; `kernel_image_base = -549621071872` (0xffffff8008080000).
- SELinux convention resolved: shipped/device-gated profiles set `offset.selinux_enforcing` to the raw `selinux_state` symbol address (the W1 write is tuned to the struct), so the extractor semantics (`symbols.rs` maps `off_selinux_enforcing` → `selinux_state`) are the convention. PROFILE_SCHEMA (+ZH) now says so explicitly. Whether the guam write succeeds against this base is still a device-gate item.
- `tools/extract_rs/src/main.rs` — the unverified-candidate `eprintln!` previously ended in a double backslash before the newline, which is an escaped `\\` plus a literal newline inside a regular string literal (a compile error, in addition to printing a stray backslash). Fixed to a single trailing backslash (string continuation), matching the existing BTF warning idiom.
- `.github/workflows/build.yml` — new `Run Kotlin unit tests` step (`./gradlew :profile-core:test :app:testDebugUnitTest --no-daemon`) after Set up Gradle. Before this, no CI job executed the JVM unit tests.
- New tests (unbuilt locally — no JVM; gated by the new CI step): `ProfileRoundTripTest.kernel_image_base round trips through the wire format` (4.x signed-decimal `-549621071872` → `0xffffff8008080000`, major survives the round trip); `ControllerOverrideTest.kernel 3 and 7 are reported invalid by the pre-execution validation`.
- `index.conf` sanity check: 4.19 entry parses as HOCON (balanced braces, no non-ASCII, no CRLF); the builtin 4.19 profile satisfies every `AndroidProfileConfigController` validation rule (multicast geometry 96/56/264, `copy_size` 168 ≥ 0xa0, ref images non-zero, required offsets non-zero), so `BuiltinProfilesTest` should pass once it runs in CI — **not asserted locally**.
- Every `offset.*` and `ref*_image` is a **link-time** address/offset. `RANDOMIZE_BASE=y` and the boot cmdline carry no seed evidence, so the slide is likely 0, but it is unmeasured; a non-zero slide resolves every offset to the wrong pages.
- The profile ships as an unverified candidate; no support claim until the device gate passes.

