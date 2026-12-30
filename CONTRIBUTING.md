# Contributing to XianStream

Thanks for your interest in contributing.

## Code contributions

Pull requests against `main` are welcome. Do not push directly to `main`; that branch publishes signed release APKs.

### Prerequisites

- Basic Android development
- Kotlin
- JDK 21
- Android Studio, or the SDK packages listed in `HANDOFF.md`

### Checks

Run `./gradlew check` before opening a pull request. CI also verifies formatting, SQLDelight migrations, unit tests, and Android lint.

## Translations

Original English strings live in `i18n/src/commonMain/moko-resources/base/`. Keep new user-facing copy there.

## Forks

Forks are allowed under the [Apache License 2.0](LICENSE). If you publish a fork:

- Change the app name and icon
- Change the `applicationId` in `app/build.gradle.kts`
- Point the in-app updater at your own releases, or disable it
