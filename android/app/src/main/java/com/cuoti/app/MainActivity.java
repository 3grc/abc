package com.cuoti.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {

    private static final String HOST = "3grc.github.io";
    private static final String ORIGIN = "https://" + HOST;
    private static final String START_URL = ORIGIN + "/abc/";
    private static final int REQ_FILE = 1001;
    private static final int REQ_CAMERA = 1002;
    private static final int REQ_PHOTO = 1003;
    private static final int REQ_EXPORT = 1004;

    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;
    private File photo;
    private Uri photoUri;
    private String exportText;
    private boolean exportJson;
    private volatile boolean offlinePage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFFF5F0E6);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);

        // 正常使用原站和 Service Worker。首次离线启动时仍保留 HTTPS 同源存储。
        WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
                .setDomain(HOST)
                .addPathHandler("/abc/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri.toString().startsWith(START_URL)) return false;
                if (request.isForMainFrame() && "https".equals(uri.getScheme())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (RuntimeException e) {
                        showMessage("无法打开外部链接");
                    }
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (!offlinePage && request.isForMainFrame() && request.getUrl().toString().startsWith(START_URL)) {
                    offlinePage = true;
                    view.loadUrl(START_URL);
                }
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (!offlinePage || !"GET".equals(request.getMethod())) return null;
                Uri uri = request.getUrl();
                if ("/abc/".equals(uri.getPath())) uri = uri.buildUpon().appendPath("index.html").build();
                return assets.shouldInterceptRequest(uri);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (!isAppPage() || fileCallback != null) {
                    callback.onReceiveValue(null);
                    return true;
                }
                fileCallback = callback;
                boolean image = false;
                for (String type : params.getAcceptTypes()) {
                    if (type.startsWith("image/")) image = true;
                }
                if (image && params.isCaptureEnabled()) {
                    if (hasCameraPermission()) takePhoto();
                    else requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PHOTO);
                } else {
                    pickFile(image, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                Uri origin = request.getOrigin();
                if (!isAppPage() || !"https".equals(origin.getScheme()) || !HOST.equals(origin.getAuthority())
                        || pendingPermission != null || fileCallback != null
                        || !java.util.Arrays.asList(request.getResources()).contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                    request.deny();
                } else if (hasCameraPermission()) {
                    request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                } else {
                    pendingPermission = request;
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
                }
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingPermission == request) pendingPermission = null;
            }
        });

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "CuotiExport", Collections.singleton(ORIGIN),
                    (view, message, origin, mainFrame, reply) -> {
                        if (!mainFrame || !isAppPage()) return;
                        if ("PRINT_PDF".equals(message.getData())) {
                            android.print.PrintManager manager = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
                            if (manager != null) manager.print("错题拾遗", view.createPrintDocumentAdapter("错题拾遗"),
                                    new android.print.PrintAttributes.Builder().setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).build());
                            else showMessage("本机未提供打印服务，请用浏览器导出 PDF");
                        } else chooseExportFile(message.getData());
                    });
        }
        webView.loadUrl(START_URL);
    }

    private boolean isAppPage() {
        return webView != null && webView.getUrl() != null && webView.getUrl().startsWith(START_URL);
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void pickFile(boolean image, boolean multiple) {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType(image ? "image/*" : "*/*");
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        try {
            startActivityForResult(Intent.createChooser(pick, image ? "选择图片" : "选择 JSON 备份"), REQ_FILE);
        } catch (RuntimeException e) {
            showMessage("无法打开文件选择器");
            finishFile(null);
        }
    }

    private void takePhoto() {
        // 系统相机通常只返回缩略图，使用私有缓存接收可供裁剪的原图。
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
            if (photo != null) photo.delete();
            photo = File.createTempFile("photo-", ".jpg", dir);
            photoUri = FileProvider.getUriForFile(this, getPackageName() + ".photos", photo);
            Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            capture.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
            capture.setClipData(ClipData.newRawUri("photo", photoUri));
            capture.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(capture, REQ_FILE);
        } catch (IOException | RuntimeException e) {
            photoUri = null;
            showMessage("相机不可用，请从相册选择");
            pickFile(true, false);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_CAMERA && pendingPermission != null) {
            if (granted && isAppPage()) pendingPermission.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else pendingPermission.deny();
            pendingPermission = null;
        } else if (requestCode == REQ_PHOTO && fileCallback != null) {
            if (!isAppPage()) finishFile(null);
            else if (granted) takePhoto();
            else {
                showMessage("未获得相机权限，请从相册选择");
                pickFile(true, false);
            }
        }
    }

    private boolean isExternalDocument(Uri uri) {
        return uri != null && "content".equals(uri.getScheme())
                && !(getPackageName() + ".photos").equals(uri.getAuthority());
    }

    private void finishFile(Uri[] result) {
        ValueCallback<Uri[]> callback = fileCallback;
        fileCallback = null;
        if (callback != null) callback.onReceiveValue(isAppPage() ? result : null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Uri selected = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (requestCode == REQ_EXPORT) {
            if (exportText != null && isExternalDocument(selected)) writeExport(selected, exportText, exportJson);
            exportText = null;
        } else if (requestCode == REQ_FILE) {
            List<Uri> uris = new ArrayList<>();
            if (photoUri != null) {
                revokeUriPermission(photoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if (resultCode == RESULT_OK && photo.length() > 0) uris.add(photoUri);
                photoUri = null;
            } else if (resultCode == RESULT_OK && data != null && data.getClipData() != null) {
                ClipData clip = data.getClipData();
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (isExternalDocument(uri)) uris.add(uri);
                }
            } else if (isExternalDocument(selected)) {
                uris.add(selected);
            }
            finishFile(uris.isEmpty() ? null : uris.toArray(new Uri[0]));
        } else {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    // 系统另存为，只写入用户选择的文件，无需存储权限。
    private void chooseExportFile(String message) {
        if (message == null || exportText != null) return;
        int split = message.indexOf('\n');
        if (split <= 0 || split > 100) return;
        String name = message.substring(0, split);
        if (!name.matches("错题拾遗-(备份|表格)-[0-9-]+[.](json|csv)")) return;
        exportJson = name.endsWith(".json");
        exportText = message.substring(split + 1);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(exportJson ? "application/json" : "text/csv");
        intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (RuntimeException e) {
            exportText = null;
            showMessage("无法选择保存位置");
        }
    }

    private void writeExport(Uri uri, String contents, boolean json) {
        new Thread(() -> {
            try (OutputStreamWriter writer = new OutputStreamWriter(
                    getContentResolver().openOutputStream(uri), StandardCharsets.UTF_8)) {
                writer.write(contents);
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> showMessage("保存失败，请换一个位置重试"));
                return;
            }
            runOnUiThread(() -> {
                if (json && isAppPage()) webView.evaluateJavascript("typeof markBackup === 'function' && markBackup()", null);
                showMessage(json ? "备份已保存" : "CSV 已保存");
            });
        }).start();
    }

    private void showMessage(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        finishFile(null);
        if (pendingPermission != null) pendingPermission.deny();
        if (photo != null) photo.delete();
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
