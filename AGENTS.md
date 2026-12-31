# Freefall Android fork

This checkout is Android-only. Keep changes within `android/` and its build/documentation support. The original repository is the `upstream` remote; preserve attribution and LICENSE.

The runtime model client is `CodexOperator`, connected through `CodexScreenPeer` to the existing Android screen session and `SkydiveAgent` input checks. The `skydive` package also retains legacy protocol/input regression tests; its name does not imply an active Skydive connection.

Keep sign-in tokens, device codes, debug keystores, recordings, screenshots and raw logs out of Git. Never copy account credentials from another app's sandbox. Install development builds alongside the original; do not uninstall user applications or clear their data.

Use JDK 17. Run `:app:ktlintFormat`, `:app:lintDebug`, `:app:testDebugUnitTest`, and `:app:assembleDebug` from `android/`. Unit tests must remain offline and credential-free. Verify the installed APK hash and changed UI on the intended USB device before reporting installation complete. Live subscription/model access requires a separate observed check.
