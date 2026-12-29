# For agents

Delta Budget is an Android app in Kotlin and Compose. What it does is in [README.md](README.md).

## Always

- **Changing anything the user sees? Read [docs/ui-rules.md](docs/ui-rules.md) first, and follow it.** Go through the list at
  its end before you are done. It also applies to small changes, and to texts.
- The app has no internet permission. Do not add it, or anything that needs it.
- The repository is public. Use made-up names and amounts in tests and examples.

## Check

```
./gradlew testDebugUnitTest assembleDebug lintDebug --parallel
```
