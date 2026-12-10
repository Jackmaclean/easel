# Infinite Worlds APK

Android wrapper for the Infinite Worlds text adventure clone.  
Uses a WebView to run the full HTML/JS app. Image generation is left as a hook for your on-device models.

## Build the APK

1. Install [Android Studio](https://developer.android.com/studio).
2. Open this folder (`InfiniteWorldsAPK`) as a project.
3. Let Gradle sync.
4. Build → Build Bundle(s) / APK(s) → Build APK(s).
5. The APK will be in `app/build/outputs/apk/debug/`.

You can also run it directly on a connected phone or emulator from Android Studio.

## Integrating Your On-Device Image Generation

The web app already has a right-side image panel. To connect your models:

1. Open `app/src/main/java/com/infiniteworlds/app/MainActivity.java`.
2. In the `ImageGenBridge` class, implement `generateImage(String prompt)`.
3. Call your existing model loading / inference code and return a base64 data URL (or a file:// path).

Example skeleton:

```java
@JavascriptInterface
public String generateImage(String prompt) {
    // Load your model if not already loaded
    // Bitmap result = YourImageModel.generate(prompt);
    // Convert Bitmap to base64 and return "data:image/png;base64,..."
    return null; // replace with real result
}
```

4. In the web app (`assets/app.js`), after a turn is generated you can call:

```javascript
if (window.AndroidImageGen && AndroidImageGen.isImageGenReady()) {
    const dataUrl = AndroidImageGen.generateImage(scenePrompt);
    if (dataUrl) {
        document.querySelector('.image-placeholder').innerHTML = 
            `<img src="${dataUrl}" style="width:100%; border-radius:12px;">`;
    }
}
```

Because the models are already on your phone, you don’t need to upload anything here — just wire your existing code into the bridge.

## Notes

- The app is fully offline for the text adventure (mock AI).  
- Replace `generateTurn()` in `assets/app.js` with a real LLM call if you want (you can also expose another JS bridge for on-device LLMs).
- Permissions: add any storage / network permissions your models need in `AndroidManifest.xml`.

Enjoy!
