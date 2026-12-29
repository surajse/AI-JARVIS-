# AI Jarvis Harness — Progress Tracker

- [x] Stage 0: Project identity, Calm Precision theme, custom adaptive icon, bundled fonts
- [x] Stage 1: Single-owner `JarvisStateMachine`, strict `JarvisAction` boundary parser, `ActionSafetyGate` (Tier 1/2/3 + `FLAG_SECURE` + banking blocklist), `UiDiffCircuitBreaker`, `AccessibilityTreePruner`
- [x] Stage 1: Offline `LocalIntentRouter` (kill-switch, SOS, hardware controls, fuzzy contacts, macros)
- [x] Stage 1: Firebase AI Logic (`GeminiAiLogicProvider` with `ThinkingLevel.LOW` + `gemini-3.5-flash-lite` failover + App Check)
- [x] Stage 1: Local-only Room DB (Audit Log, Macros, Contact Aliases, Icon Label Cache, Blocked Apps)
- [x] Stage 1: Calm Precision UI (Zero-Touch Home, Dynamic-Island Top Pill HUD, Practice Sandbox, 4-Step Caregiver Wizard, Activity Log, Settings)
- [x] Stage 1: Grounded `ActionBoundaryParser` (strict Moshi `@JsonClass` + `groundToTree` bounds/epoch resolution) & bounded 6-step `JarvisViewModel` loop with real DOM label safety checks
- [x] Stage 1: Shared `JarvisRuntimeHolder` singleton, live `JarvisOverlayService` (semantic accents, dynamic `FLAG_NOT_FOCUSABLE` touch-flag switching, interactive coral STOP button, `1.5dp` amber focus ring), `JarvisViewModel` refactored to 490 lines (`JarvisPlatformExecutor` + `CloudTaskRunner`), and zero `org.json` imports under `app/src/main/java/`
- [x] Stage 1: Overlay HUD lifecycle controls wired end-to-end (`JarvisOverlayService.start/stop` gated on `Settings.canDrawOverlays`, `isRunning: StateFlow<Boolean>`, persisted `overlayHudEnabled`, live Settings & Caregiver Wizard controls with zero dead-end toggles)
- [x] Stage 1: Fixed `UiDiffCircuitBreaker` loop-detection bug (strip volatile `epoch=<n>` header before SHA-256 hashing so identical DOMs trip `CircuitBreakerLoop`)
- [x] Stage 2 prep: Runtime `RECORD_AUDIO` gate on Home Speak button, non-blocking API 33+ `POST_NOTIFICATIONS` request before foreground HUD start, coroutine-managed earcon playback with deterministic `AudioTrack` cleanup, `SpeechRecognizer` error mapper, call-mute guard, and `AcousticEchoCanceler` availability check
- [x] Stage 2 prep: Typed `HaltReason.Completed(summary)` (removed `completedCleanly` flag) and live protected-window / sensitive-field detection (`WindowProtectionSignal` for null/empty/password windows) halting `CloudTaskRunner` before LLM calls
- [x] Stage 2 prep: Pre-API 33 `AccessibilityNodeInfo` recycling in `JarvisAccessibilityService` (`try/finally` on root and child nodes with no double-recycle before `performAction`) and `scripts/verify-jarvis.sh` gated on `./gradlew :app:testDebugUnitTest --no-daemon` plus 25 MB APK size guardrail check
- [x] Stage 2 prep: Hardware-AEC stop-spotter boundary (`KillWordDetector`, honest `NoOpPcmKillWordDetector`, `TranscriptKillWordDetector`, `AecAudioSpotter` with `AudioRecord` + `AcousticEchoCanceler` `try/finally` lifecycle and `MODE_IN_CALL` auto-mute), wired into `JarvisRuntimeHolder.spotterStatus`, `JarvisViewModel` (main-safe `SpeechRecognizer` teardown), and live Settings readiness card
- [x] Stage 1/2 prep: 55/55 unit & Robolectric tests passing (`AecAudioSpotterTest`, `JarvisRepositoryTest`, `VoiceReadinessTest`, `CloudTaskRunnerTest`, `ActionSafetyGateTest`, `ActionBoundaryParserTest`, `JarvisStateMachineTest`, `HudOverlaySpecTest`, `AccessibilityTreePrunerTest`, `UiDiffCircuitBreakerTest`, `LocalIntentRouterTest`, `ExampleRobolectricTest`, `ExampleUnitTest`)
- [ ] Stage 2: Physical device ADB validation via `scripts/verify-jarvis.sh`
- [ ] Stage 2: Drop-in on-device ONNX PCM wake/stop model weights behind `KillWordDetector`
- [ ] Stage 3: On-demand `MediaProjection` vision fallback + 10-app release APK benchmark suite
