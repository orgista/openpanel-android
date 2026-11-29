# Android entry points and XML resources: generated AAPT rules.
# Media3, Coil, OkHttp and DataStore: use the resolved libraries' consumer rules.
# App JSON uses org.json with explicit field names, not reflective model mapping.
# App reflection targets Android platform Bluetooth/status-bar methods only.
# The YouTube player WebView has no JavaScript bridge to preserve.

# PdfiumAndroid 1.9.8 has no consumer rules. libpdfiumandroid.so calls FindClass
# and NewObject with these names/signatures; other members can still optimize.
-keep,allowoptimization class com.shockwave.pdfium.util.Size {
    public <init>(int, int);
}
-keep,allowoptimization class com.shockwave.pdfium.PdfPasswordException {
    public <init>(java.lang.String);
}
# PdfiumCore's native method names are covered by the optimized Android defaults.
