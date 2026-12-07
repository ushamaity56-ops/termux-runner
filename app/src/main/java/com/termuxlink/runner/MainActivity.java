package com.termuxlink.runner;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String TERMUX_PACKAGE = "com.termux";
    private static final String TERMUX_SERVICE = "com.termux.app.RunCommandService";
    private static final String PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND";
    private static final String ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND";
    private static final String EXTRA_PATH = "com.termux.RUN_COMMAND_PATH";
    private static final String EXTRA_ARGS = "com.termux.RUN_COMMAND_ARGUMENTS";
    private static final String EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR";
    private static final String EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND";
    private static final String EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION";
    private static final String TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash";
    private static final String TERMUX_HOME = "/data/data/com.termux/files/home";
    private static final String PREFS_NAME = "termux_link_runner_prefs";
    private static final String PREF_INSTANT_RUN = "instant_run";
    private static final String PREF_EXTERNAL_READY = "external_ready";
    private static final String PREF_LAST_INPUT = "last_input";
    private static final int REQ_RUN_COMMAND = 1001;
    private static final int MAX_LOG_CHARS = 16000;

    private static final String SETUP_CMD =
            "mkdir -p ~/.termux && grep -q 'allow-external-apps' ~/.termux/termux.properties 2>/dev/null "
                    + "|| echo 'allow-external-apps = true' >> ~/.termux/termux.properties; termux-reload-settings";

    private static final String MOVIEBOX_CMD =
            "export PATH=\"$HOME/.local/bin:$PREFIX/bin:$PATH\"\n"
                    + "if command -v moviebox-tui >/dev/null 2>&1; then\n"
                    + "  moviebox-tui\n"
                    + "else\n"
                    + "  pkg update && pkg install -y curl tar termux-tools termux-am && \\\n"
                    + "  curl -fsSL https://raw.githubusercontent.com/mesamirh/MovieBox-Tui/main/install.sh | bash && \\\n"
                    + "  termux-setup-storage;\n"
                    + "  command -v moviebox-tui >/dev/null 2>&1 && moviebox-tui || \"$HOME/.local/bin/moviebox-tui\"\n"
                    + "fi";

    private EditText etInput;
    private TextView tvTermuxStatus;
    private TextView tvPreparedCmd;
    private TextView tvOutput;
    private ScrollView scrollLog;
    private LinearLayout launcherPanel;
    private LinearLayout workflowCard;
    private TextView tvWorkflowTitle;
    private TextView tvWorkflowDesc;
    private Button btnWorkflowAction;
    private FrameLayout webContainer;
    private WebView webView;
    private Button btnToggleMode;
    private Switch swInstantRun;

    private SharedPreferences prefs;
    private boolean pendingRunAfterPermission = false;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean webMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        etInput = findViewById(R.id.etInput);
        tvTermuxStatus = findViewById(R.id.tvTermuxStatus);
        tvPreparedCmd = findViewById(R.id.tvPreparedCmd);
        tvOutput = findViewById(R.id.tvOutput);
        scrollLog = findViewById(R.id.scrollLog);
        launcherPanel = findViewById(R.id.launcherPanel);
        workflowCard = findViewById(R.id.workflowCard);
        tvWorkflowTitle = findViewById(R.id.tvWorkflowTitle);
        tvWorkflowDesc = findViewById(R.id.tvWorkflowDesc);
        btnWorkflowAction = findViewById(R.id.btnWorkflowAction);
        webContainer = findViewById(R.id.webContainer);
        btnToggleMode = findViewById(R.id.btnToggleMode);
        swInstantRun = findViewById(R.id.swInstantRun);

        swInstantRun.setChecked(prefs.getBoolean(PREF_INSTANT_RUN, true));
        swInstantRun.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(PREF_INSTANT_RUN, isChecked).apply());

        String lastInput = prefs.getString(PREF_LAST_INPUT, "");
        if (!lastInput.isEmpty()) {
            etInput.setText(lastInput);
        }

        etInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePreview();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        tvTermuxStatus.setOnClickListener(v -> showSetupDialog(null));
        findViewById(R.id.btnPresetMovieBox).setOnClickListener(v -> runMovieBoxNow());
        findViewById(R.id.btnPasteRun).setOnClickListener(v -> pasteAndRun());
        findViewById(R.id.btnPaste).setOnClickListener(v -> pasteFromClipboard());
        findViewById(R.id.btnClearInput).setOnClickListener(v -> {
            etInput.setText("");
            prefs.edit().remove(PREF_LAST_INPUT).apply();
        });
        findViewById(R.id.btnRunTermux).setOnClickListener(v -> runInTermux());
        findViewById(R.id.btnInspect).setOnClickListener(v -> inspectScript());
        findViewById(R.id.btnCopy).setOnClickListener(v -> copyPreparedCommand());
        findViewById(R.id.btnRunLocal).setOnClickListener(v -> runLocalAndroidShell());
        findViewById(R.id.btnSetupGuide).setOnClickListener(v -> showSetupDialog(null));
        btnToggleMode.setOnClickListener(v -> toggleWebMode());

        updateWorkflowState();
        updatePreview();
        appendLog("Ready. Tap '▶ Run MovieBox-Tui' or 'Paste & Run Link'.\n");
        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateWorkflowState();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webContainer.removeView(webView);
            webView.destroy();
            webView = null;
        }
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RUN_COMMAND) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            updateWorkflowState();
            if (granted && pendingRunAfterPermission) {
                pendingRunAfterPermission = false;
                runInTermux();
            } else {
                pendingRunAfterPermission = false;
                if (!granted) {
                    showSetupDialog("RUN_COMMAND permission denied. If Termux was installed AFTER this app, reinstall this app so Android registers the permission.");
                }
            }
        }
    }

    private void updateWorkflowState() {
        boolean hasTermux = isTermuxInstalled();
        if (!hasTermux) {
            tvTermuxStatus.setText("Step 1: Install Termux");
            tvTermuxStatus.setTextColor(Color.parseColor("#F0B429"));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText("Step 1 of 3: Install Termux (F-Droid)");
            tvWorkflowTitle.setTextColor(Color.parseColor("#F0B429"));
            tvWorkflowDesc.setText("Install Termux first so scripts, pkg, and MovieBox-Tui run natively.");
            btnWorkflowAction.setText("Get Termux");
            btnWorkflowAction.setOnClickListener(v -> openTermuxFdroid());
            return;
        }

        boolean hasPerm = checkSelfPermission(PERM_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED;
        if (!hasPerm) {
            tvTermuxStatus.setText("Step 2: Allow Permission");
            tvTermuxStatus.setTextColor(Color.parseColor("#F0B429"));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText("Step 2 of 3: Grant Termux Permission");
            tvWorkflowTitle.setTextColor(Color.parseColor("#F0B429"));
            tvWorkflowDesc.setText("Allow Termux Link Runner to launch commands directly.");
            btnWorkflowAction.setText("Allow");
            btnWorkflowAction.setOnClickListener(v ->
                    requestPermissions(new String[]{PERM_RUN_COMMAND}, REQ_RUN_COMMAND));
            return;
        }

        boolean externalReady = prefs.getBoolean(PREF_EXTERNAL_READY, false);
        if (!externalReady) {
            tvTermuxStatus.setText("Step 3: Termux Setup");
            tvTermuxStatus.setTextColor(Color.parseColor("#6CB6FF"));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText("Step 3 of 3: Enable External Apps Once");
            tvWorkflowTitle.setTextColor(Color.parseColor("#6CB6FF"));
            tvWorkflowDesc.setText("Tap Setup to copy the 1-line command & paste it once in Termux.");
            btnWorkflowAction.setText("Setup");
            btnWorkflowAction.setOnClickListener(v -> showSetupDialog(null));
            return;
        }

        tvTermuxStatus.setText("Termux Ready");
        tvTermuxStatus.setTextColor(Color.parseColor("#3DDC84"));
        workflowCard.setVisibility(View.GONE);
    }

    private void openTermuxFdroid() {
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/"));
        startActivity(view);
    }

    private void runMovieBoxNow() {
        etInput.setText(MOVIEBOX_CMD);
        etInput.setSelection(etInput.getText().length());
        updatePreview();
        appendLog("Launching MovieBox-Tui in Termux...\n");
        runInTermux();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView getOrCreateWebView() {
        if (webView == null) {
            webView = new WebView(getApplicationContext());
            webView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            webView.setBackgroundColor(Color.parseColor("#0B0E14"));
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setCacheMode(WebSettings.LOAD_DEFAULT);
            webView.setWebViewClient(new WebViewClient());
            webContainer.addView(webView);
        }
        return webView;
    }

    private String readClipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence text = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (text != null) return text.toString().trim();
        }
        return "";
    }

    private void pasteFromClipboard() {
        String text = readClipboardText();
        if (!text.isEmpty()) {
            etInput.setText(text);
            etInput.setSelection(etInput.getText().length());
        } else {
            toast("Clipboard is empty.");
        }
    }

    private void pasteAndRun() {
        String text = readClipboardText();
        if (text.isEmpty()) {
            toast("Clipboard is empty.");
            return;
        }
        etInput.setText(text);
        etInput.setSelection(etInput.getText().length());
        updatePreview();
        runInTermux();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String incoming = null;
        boolean forceAutorun = false;

        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            Uri uri = intent.getData();
            String param = uri.getQueryParameter("link");
            if (param == null) param = uri.getQueryParameter("url");
            if (param == null) param = uri.getQueryParameter("run");
            forceAutorun = "1".equals(uri.getQueryParameter("autorun"));
            incoming = param != null ? param : uri.toString();
        } else if (Intent.ACTION_SEND.equals(action)) {
            incoming = intent.getStringExtra(Intent.EXTRA_TEXT);
        }

        if (incoming != null && !incoming.trim().isEmpty()) {
            etInput.setText(incoming.trim());
            updatePreview();
            appendLog("Loaded incoming link/text.\n");
            if (forceAutorun || swInstantRun.isChecked()) {
                appendLog("Auto-running in Termux...\n");
                mainHandler.post(this::runInTermux);
            }
        }
    }

    private boolean isTermuxInstalled() {
        try {
            getPackageManager().getPackageInfo(TERMUX_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static class ParsedTarget {
        final String command;
        final String fetchUrl;
        final boolean isWs;

        ParsedTarget(String command, String fetchUrl, boolean isWs) {
            this.command = command;
            this.fetchUrl = fetchUrl;
            this.isWs = isWs;
        }
    }

    private String cleanStuckCommands(String raw) {
        String normalized = raw.replace("\r\n", "\n").trim();
        normalized = normalized.replaceAll("(?<=\\S)\\s+(curl\\s+-fsSL\\s+https?://)", "\n$1");
        normalized = normalized.replaceAll("(?<=\\| bash|\\| sh)\\s+(termux-setup-storage)", "\n$1");
        return normalized;
    }

    private ParsedTarget parseInput(String raw) {
        String input = raw == null ? "" : raw.trim();
        if (input.isEmpty()) return new ParsedTarget("", null, false);

        if (input.matches("(?i)^wss?://.*")) {
            return new ParsedTarget(input, null, true);
        }

        Matcher ghBlob = Pattern.compile("(?i)^https?://github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$").matcher(input);
        if (ghBlob.matches()) {
            String rawUrl = "https://raw.githubusercontent.com/"
                    + ghBlob.group(1) + "/" + ghBlob.group(2) + "/" + ghBlob.group(3) + "/" + ghBlob.group(4);
            String cmd = rawUrl.toLowerCase().endsWith(".py")
                    ? "curl -fsSL \"" + rawUrl + "\" -o script.py && python3 script.py"
                    : "curl -fsSL \"" + rawUrl + "\" | bash";
            return new ParsedTarget(cmd, rawUrl, false);
        }

        Matcher ghRepo = Pattern.compile("(?i)^https?://github\\.com/([^/]+)/([^/#?]+)(?:/.*)?$").matcher(input);
        if (ghRepo.matches()) {
            String owner = ghRepo.group(1);
            String repo = ghRepo.group(2).replaceAll("(?i)\\.git$", "");
            String cmd = "pkg install -y git && git clone https://github.com/" + owner + "/" + repo + ".git && cd " + repo;
            return new ParsedTarget(cmd, null, false);
        }

        if (input.matches("(?i)^https?://\\S+$")) {
            return new ParsedTarget("curl -fsSL \"" + input + "\" | bash", input, false);
        }

        return new ParsedTarget(cleanStuckCommands(input), null, false);
    }

    private void updatePreview() {
        ParsedTarget parsed = parseInput(etInput.getText().toString());
        if (parsed.command.isEmpty()) {
            tvPreparedCmd.setText("(ready — tap ▶ Run MovieBox-Tui or paste a link)");
        } else {
            tvPreparedCmd.setText(parsed.command);
        }
    }

    private void runInTermux() {
        String rawText = etInput.getText().toString().trim();
        ParsedTarget parsed = parseInput(rawText);
        if (parsed.command.isEmpty()) {
            toast("Tap ▶ Run MovieBox-Tui or paste a link first.");
            return;
        }
        prefs.edit().putString(PREF_LAST_INPUT, rawText).apply();

        if (parsed.isWs) {
            if (!webMode) toggleWebMode();
            return;
        }
        if (!isTermuxInstalled()) {
            showSetupDialog("Termux is not installed on this phone yet. Install Termux from F-Droid first.");
            return;
        }

        if (checkSelfPermission(PERM_RUN_COMMAND) != PackageManager.PERMISSION_GRANTED) {
            pendingRunAfterPermission = true;
            requestPermissions(new String[]{PERM_RUN_COMMAND}, REQ_RUN_COMMAND);
            return;
        }

        Intent intent = new Intent();
        intent.setClassName(TERMUX_PACKAGE, TERMUX_SERVICE);
        intent.setAction(ACTION_RUN_COMMAND);
        intent.putExtra(EXTRA_PATH, TERMUX_BASH);
        intent.putExtra(EXTRA_ARGS, new String[]{"-lc", parsed.command});
        intent.putExtra(EXTRA_WORKDIR, TERMUX_HOME);
        intent.putExtra(EXTRA_BACKGROUND, false);
        intent.putExtra(EXTRA_SESSION_ACTION, "0");

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            prefs.edit().putBoolean(PREF_EXTERNAL_READY, true).apply();
            updateWorkflowState();
            appendLog("Sent to Termux -> running now.\n");
            // Bring Termux to foreground cleanly on Android 10+ even before Draw Over Apps is enabled
            mainHandler.postDelayed(() -> {
                Intent launch = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    try {
                        startActivity(launch);
                    } catch (Exception ignored) {
                    }
                }
            }, 250);
        } catch (SecurityException se) {
            prefs.edit().putBoolean(PREF_EXTERNAL_READY, false).apply();
            updateWorkflowState();
            showSetupDialog("Termux blocked external execution.\nEnable allow-external-apps = true in Termux, or reinstall Termux Link Runner if Termux was installed afterward.");
        } catch (Exception e) {
            showSetupDialog("Could not launch Termux: " + e.getMessage());
        }
    }

    private void inspectScript() {
        ParsedTarget parsed = parseInput(etInput.getText().toString());
        if (parsed.fetchUrl == null) {
            appendLog("Inspect works on direct script URLs or GitHub /blob/ file links.\n");
            return;
        }
        appendLog("Fetching " + parsed.fetchUrl + " ...\n");
        executor.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(parsed.fetchUrl).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new RuntimeException("HTTP " + code);
                }
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null && sb.length() < 8000) {
                        sb.append(line).append('\n');
                    }
                }
                String body = sb.toString();
                mainHandler.post(() -> appendLog("--- Script Preview ---\n" + body + "\n--- End Preview ---\n"));
            } catch (Exception e) {
                mainHandler.post(() -> appendLog("Fetch failed: " + e.getMessage() + "\n"));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private void runLocalAndroidShell() {
        String raw = etInput.getText().toString().trim();
        if (raw.isEmpty()) {
            toast("Type a command first (e.g. uname -a or ls).");
            return;
        }
        appendLog("$ " + raw + "\n");
        executor.execute(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", raw);
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                StringBuilder out = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null && out.length() < 8000) {
                        out.append(line).append('\n');
                    }
                }
                int exit = proc.waitFor();
                String result = out.toString();
                mainHandler.post(() -> {
                    if (!result.isEmpty()) appendLog(result);
                    appendLog("[exit " + exit + "]\n");
                });
            } catch (Exception e) {
                mainHandler.post(() -> appendLog("Local shell error: " + e.getMessage() + "\n"));
            }
        });
    }

    private void copyPreparedCommand() {
        ParsedTarget parsed = parseInput(etInput.getText().toString());
        if (parsed.command.isEmpty()) {
            toast("Nothing to copy.");
            return;
        }
        copyText(parsed.command, "Command copied");
    }

    private void copyText(String text, String msg) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Termux Command", text));
            toast(msg);
        }
    }

    private void toggleWebMode() {
        webMode = !webMode;
        if (webMode) {
            launcherPanel.setVisibility(View.GONE);
            webContainer.setVisibility(View.VISIBLE);
            btnToggleMode.setText("Launcher");
            WebView wv = getOrCreateWebView();
            String raw = etInput.getText().toString().trim();
            String url = "file:///android_asset/web/index.html";
            if (!raw.isEmpty()) {
                try {
                    url += "?link=" + URLEncoder.encode(raw, "UTF-8");
                } catch (Exception ignored) {
                }
            }
            wv.loadUrl(url);
        } else {
            webContainer.setVisibility(View.GONE);
            launcherPanel.setVisibility(View.VISIBLE);
            btnToggleMode.setText("Web Shell");
        }
    }

    private void showSetupDialog(String reason) {
        String msg = (reason != null ? reason + "\n\n" : "")
                + "One-Time Workflow:\n"
                + "1. Install Termux from F-Droid FIRST (then install Termux Link Runner).\n"
                + "2. Tap 'Copy & Open Termux', paste once in Termux, and press Enter:\n\n"
                + SETUP_CMD
                + "\n\n3. (Android 10+ optional) In Android Settings, allow 'Display over other apps' for Termux so sessions pop to front smoothly.";

        new AlertDialog.Builder(this)
                .setTitle("Termux Setup (1-Time)")
                .setMessage(msg)
                .setPositiveButton("Copy & Open Termux", (d, w) -> {
                    copyText(SETUP_CMD, "Setup command copied — paste in Termux");
                    prefs.edit().putBoolean(PREF_EXTERNAL_READY, true).apply();
                    updateWorkflowState();
                    Intent launch = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE);
                    if (launch != null) {
                        startActivity(launch);
                    } else {
                        toast("Install Termux from F-Droid first.");
                    }
                })
                .setNeutralButton("Display Over Apps", (d, w) -> {
                    try {
                        Intent overlay = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + TERMUX_PACKAGE));
                        startActivity(overlay);
                    } catch (Exception e) {
                        openTermuxFdroid();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void appendLog(String text) {
        tvOutput.append(text);
        CharSequence current = tvOutput.getText();
        if (current.length() > MAX_LOG_CHARS) {
            tvOutput.setText(current.subSequence(current.length() - MAX_LOG_CHARS, current.length()));
        }
        scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
