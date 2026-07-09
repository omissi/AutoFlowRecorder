# AutoFlow Recorder V6 - Smart Action Recorder

AutoFlow Recorder is a private Android automation app built with Kotlin and Jetpack Compose.

## V6 changes

- Removed full-screen transparent overlay completely.
- Does not use raw touch interception.
- Records stable Accessibility actions: clicks, text changes, and scrolls.
- Saves a smart node selector for every action: viewId, text, contentDescription, className, bounds.
- Replays actions using ACTION_CLICK / ACTION_SCROLL_FORWARD / ACTION_SET_TEXT first.
- Falls back to coordinate gestures only when a matching Accessibility node is not found.
- Preserves user timing with delayBeforeMs while adding small safety delays between steps.
- Floating bubble is only a tiny Accessibility overlay used to stop recording; it does not cover the screen.

## Important Android limitation

A normal Android APK cannot record raw touch coordinates from other apps without intercepting touch through an overlay, using privileged shell access, or using root-level input access. V6 avoids freezing by using a smart node-based recorder instead of a full-screen touch-capturing overlay.

## Build

Use GitHub Actions workflow: `.github/workflows/android-build.yml`

