package com.infiniteworlds.app;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

    private WebView webView;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        // Add JS interface so the web app can call native image generation
        webView.addJavascriptInterface(new ImageGenBridge(), "AndroidImageGen");

        webView.setWebViewClient(new WebViewClient());
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    /**
     * Bridge for calling your on-device image generation models from JavaScript.
     * Replace the body of generateImage with your existing model loading / inference code.
     */
    public class ImageGenBridge {
        @JavascriptInterface
        public String generateImage(String prompt) {
            // TODO: Call your on-device image generation model here.
            // Example:
            // Bitmap bitmap = YourModelManager.generate(prompt);
            // String base64 = bitmapToBase64(bitmap);
            // return "data:image/png;base64," + base64;

            // Placeholder return — the web app will show the placeholder until you implement this
            return null;
        }

        @JavascriptInterface
        public boolean isImageGenReady() {
            // Return true once your models are loaded
            return false;
        }
    }
}
