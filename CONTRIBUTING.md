# Contributing

Help is welcome.

To translate QuackTV, follow [windows/docs/TRANSLATING.md](windows/docs/TRANSLATING.md) for Windows, or [android/TRANSLATING.md](android/TRANSLATING.md) for Android. A translation is one JSON file and needs no programming.

To report a bug, open an issue that says what you did, what you expected and what happened. If you can, include the details that **Copy diagnostics** in **Settings** gives you. Don't paste your playlist address, because it often contains your password.

To change the code, follow the build and test steps in the [Windows README](windows/README.md#build-from-source) or, for Android, in [android/docs/BUILD.md](android/docs/BUILD.md). Keep each change small and add a test for new logic.

Features that bypass DRM or a provider's restrictions, or that supply channels or content, will not be accepted.
