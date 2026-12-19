# Contributing to Skytaps

Check existing issues before filing a bug or suggesting a feature. For changes to permissions, sign-in or action approval, describe the user flow and privacy impact before starting a large patch. Report vulnerabilities through the [security policy](SECURITY.md).

## Make a change

1. Fork the repository and branch from `main`. Keep each pull request focused on one change.
2. Follow the existing Kotlin and Compose style. Add a regression test for a bug when possible. Use synthetic commands and screen labels in fixtures.
3. Set up JDK 17 and the [Android SDK packages](README.md#build-and-test). Run the same checks as CI from the project root.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

The release build is unsigned. You don't need signing credentials to contribute.

## Check the behavior

For changes to controls, check that ordinary navigation runs without a prompt. Use a disposable test fixture to check that sensitive actions pause, tapping Nimbus reveals **Stop**, and switching screens cancels pending approval. For voice changes, check that typing works with the mic denied, two commands run in a single live session, and locking the phone stops capture. Test providers with synthetic data. Keep the default test suite independent of accounts and API keys.

In your pull request, explain what changed, link any related issue and list the checks you ran or skipped. Keep credentials, private screen content and raw logs out of reports, attachments and commits.

Contributions are licensed under the [MIT License](LICENSE).
