# Cover Editor

An Android photo editor that works at full resolution and saves without lossy compression.

## Features

- **Photos:** open a photo or start a blank canvas, and add more photos on top.
- **Text:** many fonts (plus your own .ttf / .otf), colour, outline, shadow, spacing and stretch.
- **Remove ✦:** one tap removes the visible Gemini star by reverse alpha blending. No AI model. Google's invisible SynthID mark stays in the picture.
- **Crop:** free, fixed ratios, or an exact width and height in pixels.
- **Split:** cut a picture into 2, 4, 8 or 16 parts and save each as its own PNG.
- **Adjust:** brightness, contrast, saturation, warmth, opacity and filters.
- **Draw:** brush, eraser and colour picker.
- **Layers and canvas:** reorder, duplicate, flip, rotate, mirror, background colour, undo and redo.

## Quality

- Imported photos are never resized.
- Edited pictures are saved as lossless PNG.
- An untouched photo can be saved byte for byte as the original file.
- Limits: edited exports do not keep EXIF data, HDR or 16-bit photos can lose colour depth, and compressed or resized pictures can keep a faint outline after Remove ✦.

## Build and install

1. Open the **Actions** tab, choose **Build**, then **Run workflow**.
2. Wait for the green tick.
3. Open **Releases** on the Code tab and download the APK.

Needs Android 10 or newer on a 64-bit (arm64) phone. Saved pictures go to `Pictures/CoverEditor`.

Keep the repository private and never delete `signing/release.keystore`. Without the same key, a new build will not install over the old app.

The build downloads the fonts (Google Fonts), so they are not stored in the repository.

## Project files

| File | What it does |
|---|---|
| `.github/workflows/build.yml` | Builds the APK and publishes the release |
| `scripts/get_fonts.sh` | Downloads the fonts during the build |
| `app/build.gradle` | App settings and libraries |
| `settings.gradle`, `gradle.properties` | Gradle setup |
| `app/src/main/AndroidManifest.xml` | App declaration |
| `app/src/main/res/` | Icon and theme |
| `MainActivity.java` | Screens, tool panels, export |
| `EditorView.java` | Canvas, touch gestures, crop and split |
| `Doc.java` | Layers and drawing (used by both screen and export) |
| `Store.java` | Opening, saving and splitting files |
| `Watermark.java` | Draws the star mask and removes the watermark |
| `Fonts.java` | Font loading |
| `Ui.java` | Buttons, sliders, colour picker, icons |

Java files are in `app/src/main/java/com/covereditor/app/`.

## Rules for future changes (people and claude)

1. Never downscale an imported photo and never save with lossy compression.
2. Screen and export must use the same drawing code in `Doc.render`.
3. Every edit must be undoable: call `editor.checkpoint()` before changing the project.
4. The interface stays pure black.
5. Do not change the signing settings or the application ID `com.covereditor.app`.

## user and repository owner (aditya) how to give him reply

1. He is 18 year old don't know anything in coding or any technicality do everything with AI (mostly claude)
2. To give him reply send all the files collectively.
3. Below the files write the full file location
4. If the file is new write a "new" in front of file location
5. After it do any explanation you (claude) wants to do
6. Everything he ask you to change is purely based on what he see and feels should happen he don't know technical terms so you have to guess what he is trying to say and understand him from his perspective.
