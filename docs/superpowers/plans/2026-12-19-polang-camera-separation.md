# Polang Camera Separation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Create an independently buildable, private GitHub-hosted Polang Camera app and remove camera entry points from PoLang without breaking shared consumers.

**Architecture:** The new repository contains native Android/iOS camera hosts plus only the beauty, inference, voice and design contracts they consume. PoLang keeps shared engines used by editor/tagging while deleting camera UI, routes and entry points. Camera-specific Agent/Chat integration is not copied into the standalone host.

**Tech Stack:** Kotlin, CameraX, Compose, Android Gradle Plugin, SwiftUI, AVFoundation, Metal, MediaPipe/MNN, XCTest, GitHub CLI.

---

### Task 1: Establish an auditable source snapshot

**Files:**
- Create: `/Users/guoshuai/AndroidStudioProjects/polang-camera/`
- Modify: `docs/superpowers/specs/2026-12-19-polang-camera-separation-design.md`
- Modify: `docs/superpowers/plans/2026-12-19-polang-camera-separation.md`

- [ ] Record `git rev-parse main` and the source root in the new repository README.
- [ ] Use `git archive` or `git show <commit>:<path>` for source copies; never copy untracked or modified files from the dirty main worktree.
- [ ] Inventory imports in `features/camera` and `Features/Camera`, then classify each as camera-owned, shared, or PoLang-only.

### Task 2: Create the standalone Android build

**Files:**
- Create: `polang-camera/settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`
- Create: `polang-camera/androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`
- Create: `polang-camera/androidApp/src/main/java/com/mamba/picme/camera/CameraApplication.kt`
- Create: `polang-camera/androidApp/src/main/java/com/mamba/picme/camera/MainActivity.kt`
- Copy: camera, beauty, MNN and required voice sources from the recorded snapshot

- [ ] Initialize a fresh Git repository on `main`; add a `.gitignore` covering `.gradle/`, `build/`, `local.properties`, signing, IDE state and user data.
- [ ] Build a minimal `:core` contract module for beauty/voice value types instead of copying PoLang's full Agent runtime.
- [ ] Register `:androidApp`, `:core`, `:engines:beauty-api`, `:engines:beauty-engine`, `:engines:mnn-core`, and `:engines:sentencepiece` only when referenced.
- [ ] The Android host's root content is the camera route. Its manifest declares only camera/microphone/media permissions used by the copied features.
- [ ] Remove camera-specific Agent/Chat actions from the standalone host rather than importing PoLang server/orchestration code.
- [ ] Run `./gradlew :androidApp:assembleDebug`; resolve each missing symbol by copying its owned source or supplying a narrow camera-local adapter, not by restoring PoLang feature packages wholesale.

### Task 3: Create the standalone iOS build

**Files:**
- Create: `polang-camera/iosApp/project.yml`, `iosApp/Podfile`
- Create: `polang-camera/iosApp/PoLang/App/PoLangCameraApp.swift`
- Create: `polang-camera/iosApp/PoLang/DI/AppContainer.swift`
- Copy: `Features/Camera/`, required design system, localisation, framework and camera test files

- [ ] Use an `@main` SwiftUI host whose root is `CameraPreviewView(isActive: true)` with no gallery/Chat dependency.
- [ ] Supply a camera-local `AppContainer` with only `mediaBridge` and `beautyParams` used by the camera view hierarchy.
- [ ] Remove avatar-only callback/state from the standalone host; retain ordinary capture-to-Photos behavior.
- [ ] Configure camera/photo purpose strings and background-free lifecycle.
- [ ] Run `xcodegen generate`, `pod install`, then `xcodebuild -workspace PoLang.xcworkspace -scheme PoLang -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build`.
- [ ] If simulator linking reaches the known arm64-only MNN limitation, report it instead of weakening the production framework.

### Task 4: Verify the standalone product

**Files:**
- Copy and adapt: `polang-camera/androidApp/src/test/java/com/mamba/picme/features/camera/`
- Create: `polang-camera/iosApp/PoLangTests/`
- Create: `polang-camera/README.md`, `LICENSE` only if a license has been explicitly chosen

- [ ] Run existing camera unit tests on both platforms and preserve coordinate, state-machine and beauty regressions.
- [ ] Run Android `./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug`.
- [ ] On a connected device, verify permission denial/approval, preview, flip, capture, filter/beauty changes, background/resume and absence of PoLang-only navigation.
- [ ] Inspect `git status` and `git ls-files` for build artifacts, user media, signing, tokens and local configuration.

### Task 5: Remove camera entry points from PoLang

**Files:**
- Delete: `androidApp/src/main/java/com/mamba/picme/features/camera/`
- Delete: `iosApp/PoLang/Features/Camera/`
- Modify: Android `MainActivity.kt`, `navigation/Screen.kt`, main pager, settings, manifest and resources
- Modify: iOS `MainTabView.swift`, `AppContainer.swift`, settings and localisation
- Delete: camera-specific test files on both platforms

- [ ] Delete routes and avatar/camera entry points before deleting shared implementations.
- [ ] Keep `engines/` and shared types referenced by editor, tagging or other remaining features; prove zero references before any additional pruning.
- [ ] Remove only permissions/resources/tests made unused by this deletion.
- [ ] Replace avatar capture entry points with an explicit non-camera behavior or remove the entry point; no dead buttons.
- [ ] Update affected AGENTS.md, PRODUCT/FEATURES and screen specs to say that Polang Camera is a separate private repository.

### Task 6: Verify PoLang after removal

- [ ] Run `./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug`.
- [ ] Run `JITPACK=true ./gradlew :shared:jvmTest`.
- [ ] Build iOS for `generic/platform=iOS` with `CODE_SIGNING_ALLOWED=NO`.
- [ ] Run document sync, token generation check and `git diff --check`.
- [ ] Exercise gallery, person, editor, organize and Chat entry paths on available devices; do not fix unrelated pre-existing failures in this task.

### Task 7: Publish only the verified new repository

- [ ] Review `git diff --cached` and the exact tracked-file list.
- [ ] Create the remote with `gh repo create littleseven/polang-camera --private --source . --remote origin --push` from `/Users/guoshuai/AndroidStudioProjects/polang-camera`.
- [ ] Confirm `gh repo view littleseven/polang-camera --json name,visibility,url` reports `PRIVATE`.
- [ ] Leave PoLang on `chore/camera-separation`; do not merge or push it without a separate user decision.
- [ ] Report both source roots, commit IDs, remote URL, tests, device coverage and remaining limitations.
