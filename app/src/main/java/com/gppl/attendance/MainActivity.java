package com.gppl.attendance;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.android.gms.tasks.Tasks;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class MainActivity extends AppCompatActivity {

    public static final String DEFAULT_SCRIPT_URL = "YOUR_WEB_APP_URL_HERE";
    public static final String DEFAULT_SITES_JSON = "[{\"name\":\"GPPL Raipur Main Site\",\"lat\":21.2403,\"lng\":81.6840,\"radius\":100}]";

    public static final String PREFS_NAME = "GPPL_ATTENDANCE_PREFS";
    public static final String KEY_EMP_NAME = "employee_name";
    public static final String KEY_DEVICE_ID = "device_id";
    public static final String KEY_SCRIPT_URL = "script_url";
    public static final String KEY_CACHED_SITES = "cached_sites_json";

    private FusedLocationProviderClient fusedLocationClient;
    private SharedPreferences prefs;

    private EditText etEmployeeName;
    private EditText etScriptUrl;
    private TextView tvDeviceId;
    private TextView tvGpsStatus;
    private TextView tvServerResponse;
    private ImageView ivSelfiePreview;
    private Button btnCheckIn;
    private Button btnCheckOut;

    private String pendingAction = "";
    private String capturedSelfieBase64 = "";

    private static class SitePoint {
        String name;
        double lat;
        double lng;
        float radius;
    }

    private static class NearestSiteResult {
        SitePoint site;
        int distanceMeters;
    }

    private final ActivityResultLauncher<Intent> cameraLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Bundle extras = result.getData().getExtras();
                    Bitmap rawBitmap = extras != null ? (Bitmap) extras.get("data") : null;
                    if (rawBitmap != null) {
                        Bitmap scaled = scaleBitmap(rawBitmap, 480);
                        ivSelfiePreview.setImageBitmap(scaled);
                        ivSelfiePreview.setVisibility(View.VISIBLE);
                        capturedSelfieBase64 = bitmapToBase64(scaled, 60);
                        verifyLocationAndSubmit(pendingAction, capturedSelfieBase64);
                    } else {
                        setStatus("Selfie capture failed. Attendance blocked.", Color.parseColor("#D9534F"));
                    }
                } else {
                    setStatus("Live selfie is mandatory! Attendance cancelled.", Color.parseColor("#D9534F"));
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

        String deviceId = prefs.getString(KEY_DEVICE_ID, null);
        if (deviceId == null || deviceId.isEmpty()) {
            deviceId = "GPPL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            prefs.edit().putString(KEY_DEVICE_ID, deviceId).apply();
        }

        buildBrandUI(deviceId);
        requestAllRequiredPermissions();
        requestBatteryOptimizationExemption();
        schedulePeriodicLocationWorker();
        syncSitesFromServer();
        refreshLiveDistancePreview();
    }

    private void buildBrandUI(String deviceId) {
        int gpplSkyBlue = Color.parseColor("#00AEEF");
        int gpplDeepNavy = Color.parseColor("#0B4F6C");
        int gpplGold = Color.parseColor("#F7B500");
        int bgLight = Color.parseColor("#F4F8FB");

        ScrollView scrollView = new ScrollView(this);
        scrollView.setBackgroundColor(bgLight);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 48, 40, 48);
        scrollView.addView(root);

        LinearLayout headerCard = new LinearLayout(this);
        headerCard.setOrientation(LinearLayout.VERTICAL);
        headerCard.setGravity(Gravity.CENTER_HORIZONTAL);
        headerCard.setPadding(32, 32, 32, 32);
        headerCard.setBackground(createRoundedBg(Color.WHITE, 28, gpplSkyBlue, 3));

        ImageView logoView = new ImageView(this);
        logoView.setImageResource(R.drawable.ic_gppl_logo);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(210, 210);
        logoView.setLayoutParams(logoParams);
        headerCard.addView(logoView);

        TextView tvCompany = new TextView(this);
        tvCompany.setText("GOURAV PROJECT PRIVATE LIMITED");
        tvCompany.setTextColor(gpplSkyBlue);
        tvCompany.setTextSize(15);
        tvCompany.setTypeface(null, Typeface.BOLD);
        tvCompany.setGravity(Gravity.CENTER);
        headerCard.addView(tvCompany);

        TextView tvAppTitle = new TextView(this);
        tvAppTitle.setText("GPPL Multi-Site Geofence Attendance");
        tvAppTitle.setTextColor(gpplDeepNavy);
        tvAppTitle.setTextSize(13);
        tvAppTitle.setGravity(Gravity.CENTER);
        tvAppTitle.setPadding(0, 6, 0, 14);
        headerCard.addView(tvAppTitle);

        tvDeviceId = new TextView(this);
        tvDeviceId.setText("LOCKED DEVICE ID: " + deviceId);
        tvDeviceId.setTextColor(gpplDeepNavy);
        tvDeviceId.setTextSize(12);
        tvDeviceId.setTypeface(null, Typeface.BOLD);
        tvDeviceId.setPadding(24, 10, 24, 10);
        tvDeviceId.setBackground(createRoundedBg(Color.parseColor("#FFF8E1"), 16, gpplGold, 2));
        headerCard.addView(tvDeviceId);

        root.addView(headerCard);

        LinearLayout formCard = new LinearLayout(this);
        formCard.setOrientation(LinearLayout.VERTICAL);
        formCard.setPadding(32, 32, 32, 32);
        LinearLayout.LayoutParams cardMargin = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardMargin.setMargins(0, 28, 0, 24);
        formCard.setLayoutParams(cardMargin);
        formCard.setBackground(createRoundedBg(Color.WHITE, 28, Color.parseColor("#DCE6EE"), 2));

        TextView lblName = new TextView(this);
        lblName.setText("Employee Full Name (1-to-1 Device Locked)");
        lblName.setTextColor(gpplDeepNavy);
        lblName.setTypeface(null, Typeface.BOLD);
        lblName.setTextSize(13);
        formCard.addView(lblName);

        etEmployeeName = new EditText(this);
        etEmployeeName.setHint("Enter your full name");
        etEmployeeName.setText(prefs.getString(KEY_EMP_NAME, ""));
        etEmployeeName.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        etEmployeeName.setPadding(24, 22, 24, 22);
        etEmployeeName.setBackground(createRoundedBg(bgLight, 16, gpplDeepNavy, 2));
        LinearLayout.LayoutParams inputMargin = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inputMargin.setMargins(0, 10, 0, 20);
        etEmployeeName.setLayoutParams(inputMargin);
        formCard.addView(etEmployeeName);

        TextView lblUrl = new TextView(this);
        lblUrl.setText("Apps Script Web App URL");
        lblUrl.setTextColor(gpplDeepNavy);
        lblUrl.setTypeface(null, Typeface.BOLD);
        lblUrl.setTextSize(12);
        formCard.addView(lblUrl);

        etScriptUrl = new EditText(this);
        etScriptUrl.setHint("https://script.google.com/macros/s/.../exec");
        String savedUrl = prefs.getString(KEY_SCRIPT_URL, DEFAULT_SCRIPT_URL);
        if (!"YOUR_WEB_APP_URL_HERE".equals(savedUrl)) {
            etScriptUrl.setText(savedUrl);
        }
        etScriptUrl.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        etScriptUrl.setTextSize(12);
        etScriptUrl.setPadding(24, 18, 24, 18);
        etScriptUrl.setBackground(createRoundedBg(bgLight, 16, Color.parseColor("#B0C4D4"), 2));
        etScriptUrl.setLayoutParams(inputMargin);
        formCard.addView(etScriptUrl);

        Button btnSaveProfile = new Button(this);
        btnSaveProfile.setText("SAVE & SYNC ALL SITES");
        btnSaveProfile.setTextColor(Color.WHITE);
        btnSaveProfile.setTypeface(null, Typeface.BOLD);
        btnSaveProfile.setBackground(createRoundedBg(gpplDeepNavy, 18, gpplDeepNavy, 0));
        btnSaveProfile.setOnClickListener(v -> saveProfile());
        formCard.addView(btnSaveProfile);

        root.addView(formCard);

        tvGpsStatus = new TextView(this);
        tvGpsStatus.setText("Checking nearest GPPL Site...");
        tvGpsStatus.setTextColor(gpplDeepNavy);
        tvGpsStatus.setTextSize(13);
        tvGpsStatus.setTypeface(null, Typeface.BOLD);
        tvGpsStatus.setGravity(Gravity.CENTER);
        tvGpsStatus.setPadding(24, 20, 24, 20);
        tvGpsStatus.setBackground(createRoundedBg(Color.parseColor("#E3F6FD"), 18, gpplSkyBlue, 2));
        root.addView(tvGpsStatus);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowMargin = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowMargin.setMargins(0, 24, 0, 20);
        btnRow.setLayoutParams(rowMargin);

        btnCheckIn = new Button(this);
        btnCheckIn.setText("CHECK IN");
        btnCheckIn.setTextColor(Color.WHITE);
        btnCheckIn.setTypeface(null, Typeface.BOLD);
        btnCheckIn.setTextSize(15);
        btnCheckIn.setBackground(createRoundedBg(Color.parseColor("#1E8E3E"), 20, Color.parseColor("#1E8E3E"), 0));
        LinearLayout.LayoutParams leftBtnParams = new LinearLayout.LayoutParams(0, 140, 1f);
        leftBtnParams.setMargins(0, 0, 12, 0);
        btnCheckIn.setLayoutParams(leftBtnParams);
        btnCheckIn.setOnClickListener(v -> startSelfieAttendanceFlow("Check In"));

        btnCheckOut = new Button(this);
        btnCheckOut.setText("CHECK OUT");
        btnCheckOut.setTextColor(Color.WHITE);
        btnCheckOut.setTypeface(null, Typeface.BOLD);
        btnCheckOut.setTextSize(15);
        btnCheckOut.setBackground(createRoundedBg(Color.parseColor("#D93025"), 20, Color.parseColor("#D93025"), 0));
        LinearLayout.LayoutParams rightBtnParams = new LinearLayout.LayoutParams(0, 140, 1f);
        rightBtnParams.setMargins(12, 0, 0, 0);
        btnCheckOut.setLayoutParams(rightBtnParams);
        btnCheckOut.setOnClickListener(v -> startSelfieAttendanceFlow("Check Out"));

        btnRow.addView(btnCheckIn);
        btnRow.addView(btnCheckOut);
        root.addView(btnRow);

        ivSelfiePreview = new ImageView(this);
        ivSelfiePreview.setVisibility(View.GONE);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(260, 260);
        previewParams.gravity = Gravity.CENTER_HORIZONTAL;
        previewParams.setMargins(0, 8, 0, 16);
        ivSelfiePreview.setLayoutParams(previewParams);
        root.addView(ivSelfiePreview);

        tvServerResponse = new TextView(this);
        tvServerResponse.setText("Ready. Multi-site 30-min GPS Tracking Active.");
        tvServerResponse.setTextColor(gpplDeepNavy);
        tvServerResponse.setTextSize(13);
        tvServerResponse.setGravity(Gravity.CENTER);
        tvServerResponse.setPadding(24, 24, 24, 24);
        tvServerResponse.setBackground(createRoundedBg(Color.WHITE, 18, Color.parseColor("#DCE6EE"), 2));
        root.addView(tvServerResponse);

        setContentView(scrollView);
    }

    private GradientDrawable createRoundedBg(int fillColor, float radius, int strokeColor, int strokeWidth) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(radius);
        if (strokeWidth > 0) {
            gd.setStroke(strokeWidth, strokeColor);
        }
        return gd;
    }

    private void saveProfile() {
        String name = etEmployeeName.getText().toString().trim();
        String url = etScriptUrl.getText().toString().trim();

        if (name.isEmpty()) {
            Toast.makeText(this, "Please enter Employee Full Name", Toast.LENGTH_SHORT).show();
            return;
        }
        if (url.isEmpty() || !url.startsWith("https://")) {
            Toast.makeText(this, "Please enter valid Apps Script HTTPS URL", Toast.LENGTH_SHORT).show();
            return;
        }

        prefs.edit()
                .putString(KEY_EMP_NAME, name)
                .putString(KEY_SCRIPT_URL, url)
                .apply();

        Toast.makeText(this, "Saved! Syncing all active sites...", Toast.LENGTH_SHORT).show();
        syncSitesFromServer();
    }

    private void syncSitesFromServer() {
        String scriptUrl = prefs.getString(KEY_SCRIPT_URL, DEFAULT_SCRIPT_URL);
        if (scriptUrl.isEmpty() || "YOUR_WEB_APP_URL_HERE".equals(scriptUrl)) {
            return;
        }

        new Thread(() -> {
            try {
                URL url = new URL(scriptUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                JSONObject resp = new JSONObject(sb.toString());
                JSONArray sitesArr = resp.optJSONArray("sites");
                if (sitesArr != null && sitesArr.length() > 0) {
                    prefs.edit().putString(KEY_CACHED_SITES, sitesArr.toString()).apply();
                    runOnUiThread(() -> {
                        setStatus("Synced " + sitesArr.length() + " active GPPL site(s).", Color.parseColor("#0B4F6C"));
                        refreshLiveDistancePreview();
                    });
                }
            } catch (Exception ignored) {
            }
        }).start();
    }

    private List<SitePoint> getSavedSitesList() {
        List<SitePoint> list = new ArrayList<>();
        try {
            String raw = prefs.getString(KEY_CACHED_SITES, DEFAULT_SITES_JSON);
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                SitePoint sp = new SitePoint();
                sp.name = o.optString("name", "GPPL Site");
                sp.lat = o.optDouble("lat", 21.2403);
                sp.lng = o.optDouble("lng", 81.6840);
                sp.radius = (float) o.optDouble("radius", 100.0);
                list.add(sp);
            }
        } catch (Exception ignored) {
        }
        if (list.isEmpty()) {
            SitePoint def = new SitePoint();
            def.name = "GPPL Raipur Main Site";
            def.lat = 21.2403;
            def.lng = 81.6840;
            def.radius = 100f;
            list.add(def);
        }
        return list;
    }

    private NearestSiteResult findNearestSite(double userLat, double userLng) {
        List<SitePoint> sites = getSavedSitesList();
        NearestSiteResult best = null;
        for (SitePoint s : sites) {
            float[] res = new float[1];
            Location.distanceBetween(s.lat, s.lng, userLat, userLng, res);
            int dist = Math.round(res[0]);
            if (best == null || dist < best.distanceMeters) {
                best = new NearestSiteResult();
                best.site = s;
                best.distanceMeters = dist;
            }
        }
        return best;
    }

    private void startSelfieAttendanceFlow(String action) {
        String name = etEmployeeName.getText().toString().trim();
        String url = etScriptUrl.getText().toString().trim();

        if (name.isEmpty()) {
            Toast.makeText(this, "Enter Employee Name first!", Toast.LENGTH_SHORT).show();
            return;
        }
        if (url.isEmpty() || !url.startsWith("https://")) {
            Toast.makeText(this, "Enter Apps Script Web App URL first!", Toast.LENGTH_SHORT).show();
            return;
        }

        prefs.edit().putString(KEY_EMP_NAME, name).putString(KEY_SCRIPT_URL, url).apply();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestAllRequiredPermissions();
            Toast.makeText(this, "Please grant Camera & Location permissions first.", Toast.LENGTH_LONG).show();
            return;
        }

        pendingAction = action;
        capturedSelfieBase64 = "";

        Intent cameraIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        cameraIntent.putExtra("android.intent.extras.CAMERA_FACING", 1);
        cameraIntent.putExtra("android.intent.extras.LENS_FACING_FRONT", 1);
        cameraIntent.putExtra("android.intent.extra.USE_FRONT_CAMERA", true);

        try {
            cameraLauncher.launch(cameraIntent);
        } catch (Exception e) {
            setStatus("No camera app available on device.", Color.parseColor("#D9534F"));
        }
    }

    @SuppressLint("MissingPermission")
    private void verifyLocationAndSubmit(String action, String base64Photo) {
        setStatus("Checking High-Accuracy GPS against all GPPL Sites...", Color.parseColor("#0B4F6C"));
        btnCheckIn.setEnabled(false);
        btnCheckOut.setEnabled(false);

        CancellationTokenSource cts = new CancellationTokenSource();
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.getToken())
                .addOnSuccessListener(location -> {
                    if (location == null) {
                        enableButtons();
                        setStatus("Unable to lock GPS signal. Turn ON Location & try outdoors.", Color.parseColor("#D9534F"));
                        return;
                    }

                    NearestSiteResult nearest = findNearestSite(location.getLatitude(), location.getLongitude());
                    int distanceMeters = nearest.distanceMeters;
                    String siteName = nearest.site.name;
                    float allowedRadius = nearest.site.radius;

                    tvGpsStatus.setText("Nearest Site: " + siteName + " (" + distanceMeters + "m)");

                    if (distanceMeters > allowedRadius) {
                        enableButtons();
                        setStatus("Blocked! Nearest site is '" + siteName + "' (" + distanceMeters + "m away, Max: " + Math.round(allowedRadius) + "m).", Color.parseColor("#D93025"));
                        if (distanceMeters > 1500) {
                            sendPayloadToBackend(action, location.getLatitude(), location.getLongitude(), base64Photo, false);
                        }
                        return;
                    }

                    setStatus("Inside " + siteName + " (" + distanceMeters + "m). Uploading Selfie...", Color.parseColor("#00AEEF"));
                    sendPayloadToBackend(action, location.getLatitude(), location.getLongitude(), base64Photo, true);
                })
                .addOnFailureListener(e -> {
                    enableButtons();
                    setStatus("GPS Error: " + e.getMessage(), Color.parseColor("#D9534F"));
                });
    }

    private void sendPayloadToBackend(String action, double lat, double lng, String base64Photo, boolean updateUiSuccess) {
        String name = prefs.getString(KEY_EMP_NAME, "");
        String deviceId = prefs.getString(KEY_DEVICE_ID, "");
        String scriptUrl = prefs.getString(KEY_SCRIPT_URL, DEFAULT_SCRIPT_URL);
        String deviceInfo = Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")";

        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("name", name);
                json.put("action", action);
                json.put("deviceId", deviceId);
                json.put("deviceInfo", deviceInfo);
                json.put("lat", lat);
                json.put("lng", lng);
                json.put("photoBase64", base64Photo);

                String responseStr = postJsonToAppsScript(scriptUrl, json.toString());
                JSONObject respJson = new JSONObject(responseStr);
                String status = respJson.optString("status", "error");
                String msg = respJson.optString("message", "Unknown response");

                runOnUiThread(() -> {
                    enableButtons();
                    if (updateUiSuccess) {
                        int color = "success".equalsIgnoreCase(status)
                                ? Color.parseColor("#1E8E3E")
                                : Color.parseColor("#D93025");
                        setStatus(msg, color);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    enableButtons();
                    if (updateUiSuccess) {
                        setStatus("Network/Server Error: " + e.getMessage(), Color.parseColor("#D93025"));
                    }
                });
            }
        }).start();
    }

    @SuppressLint("MissingPermission")
    private void refreshLiveDistancePreview() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
            if (location != null) {
                NearestSiteResult nearest = findNearestSite(location.getLatitude(), location.getLongitude());
                int dist = nearest.distanceMeters;
                float rad = nearest.site.radius;
                tvGpsStatus.setText(dist <= rad
                        ? "Inside " + nearest.site.name + " (" + dist + "m / " + Math.round(rad) + "m)"
                        : "Nearest: " + nearest.site.name + " (" + dist + "m away)");
            }
        });
    }

    private void enableButtons() {
        btnCheckIn.setEnabled(true);
        btnCheckOut.setEnabled(true);
    }

    private void setStatus(String text, int color) {
        tvServerResponse.setText(text);
        tvServerResponse.setTextColor(color);
    }

    private Bitmap scaleBitmap(Bitmap src, int maxWidth) {
        int width = src.getWidth();
        int height = src.getHeight();
        if (width <= maxWidth) return src;
        float ratio = (float) maxWidth / width;
        int newHeight = Math.round(height * ratio);
        return Bitmap.createScaledBitmap(src, maxWidth, newHeight, true);
    }

    private String bitmapToBase64(Bitmap bitmap, int quality) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos);
        byte[] bytes = baos.toByteArray();
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    private void requestAllRequiredPermissions() {
        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), 101);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 102);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 102);
            }
        }
        refreshLiveDistancePreview();
    }

    @SuppressLint("BatteryLife")
    private void requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                try {
                    Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void schedulePeriodicLocationWorker() {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest workRequest = new PeriodicWorkRequest.Builder(
                LocationWorker.class, 30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "GPPL_30MIN_GPS_TRACKER",
                ExistingPeriodicWorkPolicy.KEEP,
                workRequest
        );
    }

    public static String postJsonToAppsScript(String targetUrl, String jsonPayload) throws Exception {
        URL url = new URL(targetUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(20000);
        conn.setDoOutput(true);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(jsonPayload.getBytes(StandardCharsets.UTF_8));
        }

        int code = conn.getResponseCode();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream(),
                StandardCharsets.UTF_8
        ));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        return sb.toString();
    }

    public static class LocationWorker extends Worker {

        public LocationWorker(@NonNull Context context, @NonNull WorkerParameters params) {
            super(context, params);
        }

        @NonNull
        @Override
        @SuppressLint("MissingPermission")
        public Result doWork() {
            Context context = getApplicationContext();
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String name = prefs.getString(KEY_EMP_NAME, "");
            String deviceId = prefs.getString(KEY_DEVICE_ID, "");
            String scriptUrl = prefs.getString(KEY_SCRIPT_URL, DEFAULT_SCRIPT_URL);

            if (name.isEmpty() || deviceId.isEmpty() || scriptUrl.isEmpty() || "YOUR_WEB_APP_URL_HERE".equals(scriptUrl)) {
                return Result.success();
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                return Result.retry();
            }

            try {
                FusedLocationProviderClient client = LocationServices.getFusedLocationProviderClient(context);
                CancellationTokenSource cts = new CancellationTokenSource();
                Location location = Tasks.await(
                        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.getToken()),
                        15, TimeUnit.SECONDS
                );

                if (location == null) {
                    location = Tasks.await(client.getLastLocation(), 10, TimeUnit.SECONDS);
                }

                if (location != null) {
                    JSONObject json = new JSONObject();
                    json.put("name", name);
                    json.put("action", "AUTO_PING");
                    json.put("deviceId", deviceId);
                    json.put("deviceInfo", Build.MANUFACTURER + " " + Build.MODEL);
                    json.put("lat", location.getLatitude());
                    json.put("lng", location.getLongitude());
                    json.put("photoBase64", "");

                    postJsonToAppsScript(scriptUrl, json.toString());
                }
                return Result.success();
            } catch (Exception e) {
                return Result.retry();
            }
        }
    }
}
