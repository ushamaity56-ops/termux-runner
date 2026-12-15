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
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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

    // 32-bit MovieBox-TUI distribution (unofficial build of v0.1.30, built from
    // the exact same upstream source with zero code changes - only the CPU
    // target differs). The official installer only ships an arm64 Termux asset
    // and rejects 32-bit phones, so 32-bit phones use this installer instead.
    // Hosted permanently in this repo (moviebox-arm32/ on the improve-ui
    // branch) - no expiry. The tarball is stored base64-encoded because the
    // GitHub connector cannot upload binaries; the installer decodes it and
    // verifies the SHA-256 before installing. Tarball SHA-256:
    // 9c25f80dce4f7592ed9266bb0bd6913ecf932055d9799982095ba20df545f433
    private static final String MOVIEBOX_ARM32_INSTALLER_URL =
            "https://raw.githubusercontent.com/ushamaity56-ops/termux-runner/improve-ui/moviebox-arm32/install-arm32.sh";

    private static final String MOVIEBOX_CMD =
            "export PATH=\"$HOME/.local/bin:$PREFIX/bin:$PATH\"\n"
                    + "if command -v moviebox-tui >/dev/null 2>&1; then\n"
                    + "  moviebox-tui\n"
                    + "else\n"
                    // Preflight: a newer curl with an old openssl breaks with
                    // "cannot locate symbol SSL_set_quic_tls_early_data_enabled"
                    // and the installer never downloads. Repair packages first.
                    // NOTE: plain upgrade HOLDS BACK openssl, so curl stays
                    // broken even when upgrade succeeds - full-upgrade is
                    // required, it pulls the held-back openssl update.
                    + "  if ! curl --version >/dev/null 2>&1; then\n"
                    + "    echo 'curl looks broken - repairing packages first (full-upgrade)...'\n"
                    + "    apt update && apt full-upgrade -y || { dpkg --configure -a; apt update && apt full-upgrade -y; }\n"
                    + "    curl --version >/dev/null 2>&1 || echo 'curl is still broken: in Termux run termux-change-repo, pick the official origin repo, then apt update && apt full-upgrade -y'\n"
                    + "  fi\n"
                    + "  pkg update && pkg install -y curl tar termux-tools termux-am && \\\n"
                    // Pick the installer for this phone's chip: 64-bit phones
                    // use the official installer, 32-bit phones use our arm32 build.
                    + "  case \"$(uname -m)\" in\n"
                    + "    aarch64|arm64)\n"
                    + "      curl -fsSL https://raw.githubusercontent.com/mesamirh/MovieBox-Tui/main/install.sh | bash ;;\n"
                    + "    armv7l|armv7|arm|armv8l)\n"
                    + "      curl -fsSL " + MOVIEBOX_ARM32_INSTALLER_URL + " | bash ;;\n"
                    + "    *)\n"
                    + "      echo \"This phone's chip ($(uname -m)) has no MovieBox-Tui build. 64-bit and 32-bit ARM are supported.\"; exit 1 ;;\n"
                    + "  esac && \\\n"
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
    private Button btnInspect;
    private ProgressBar pbInspect;
    private ProgressBar webProgress;
    private TextView tvLogEmpty;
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
        btnInspect = findViewById(R.id.btnInspect);
        pbInspect = findViewById(R.id.pbInspect);
        webProgress = findViewById(R.id.webProgress);
        tvLogEmpty = findViewById(R.id.tvLogEmpty);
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
                    showSetupDialog(getString(R.string.error_permission_denied));
                }
            }
        }
    }

    private void updateWorkflowState() {
        boolean hasTermux = isTermuxInstalled();
        if (!hasTermux) {
            tvTermuxStatus.setText(R.string.status_step1);
            tvTermuxStatus.setTextColor(getColor(R.color.colorWarning));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText(R.string.workflow_title_install);
            tvWorkflowTitle.setTextColor(getColor(R.color.colorWarning));
            tvWorkflowDesc.setText(R.string.workflow_desc_install);
            btnWorkflowAction.setText(R.string.workflow_action_install);
            btnWorkflowAction.setOnClickListener(v -> openTermuxFdroid());
            return;
        }

        boolean hasPerm = checkSelfPermission(PERM_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED;
        if (!hasPerm) {
            tvTermuxStatus.setText(R.string.status_step2);
            tvTermuxStatus.setTextColor(getColor(R.color.colorWarning));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText(R.string.workflow_title_permission);
            tvWorkflowTitle.setTextColor(getColor(R.color.colorWarning));
            tvWorkflowDesc.setText(R.string.workflow_desc_permission);
            btnWorkflowAction.setText(R.string.workflow_action_permission);
            btnWorkflowAction.setOnClickListener(v ->
                    requestPermissions(new String[]{PERM_RUN_COMMAND}, REQ_RUN_COMMAND));
            return;
        }

        boolean externalReady = prefs.getBoolean(PREF_EXTERNAL_READY, false);
        if (!externalReady) {
            tvTermuxStatus.setText(R.string.status_step3);
            tvTermuxStatus.setTextColor(getColor(R.color.colorInfo));
            workflowCard.setVisibility(View.VISIBLE);
            tvWorkflowTitle.setText(R.string.workflow_title_setup);
            tvWorkflowTitle.setTextColor(getColor(R.color.colorInfo));
            tvWorkflowDesc.setText(isXiaomi()
                    ? R.string.workflow_desc_setup_miui
                    : R.string.workflow_desc_setup);
            btnWorkflowAction.setText(R.string.workflow_action_setup);
            btnWorkflowAction.setOnClickListener(v -> copySetupAndOpenTermux());
            return;
        }

        tvTermuxStatus.setText(R.string.status_ready);
        tvTermuxStatus.setTextColor(getColor(R.color.colorAccent));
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
        appendLog(getString(R.string.log_launching_moviebox));
        runInTermux();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView getOrCreateWebView() {
        if (webView == null) {
            webView = new WebView(getApplicationContext());
            webView.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            webView.setBackgroundColor(getColor(R.color.colorBackground));
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setCacheMode(WebSettings.LOAD_DEFAULT);
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    webProgress.setVisibility(View.VISIBLE);
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    webProgress.setVisibility(View.GONE);
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame()) {
                        webProgress.setVisibility(View.GONE);
                        toast(getString(R.string.toast_web_load_failed));
                    }
                }
            });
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
            toast(getString(R.string.toast_clipboard_empty));
        }
    }

    private void pasteAndRun() {
        String text = readClipboardText();
        if (text.isEmpty()) {
            toast(getString(R.string.toast_clipboard_empty));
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
            appendLog(getString(R.string.log_loaded_incoming));
            if (forceAutorun || swInstantRun.isChecked()) {
                appendLog(getString(R.string.log_auto_running));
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
            tvPreparedCmd.setText(R.string.preview_empty);
        } else {
            tvPreparedCmd.setText(parsed.command);
        }
    }

    private void runInTermux() {
        String rawText = etInput.getText().toString().trim();
        ParsedTarget parsed = parseInput(rawText);
        if (parsed.command.isEmpty()) {
            toast(getString(R.string.toast_need_input));
            return;
        }
        prefs.edit().putString(PREF_LAST_INPUT, rawText).apply();

        if (parsed.isWs) {
            if (!webMode) toggleWebMode();
            return;
        }
        if (!isTermuxInstalled()) {
            showSetupDialog(getString(R.string.error_termux_missing));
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
            appendLog(getString(R.string.log_sent_termux));
            // Bring Termux to foreground directly from this foreground app (no Display Over Apps needed)
            Intent launch = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                try {
                    startActivity(launch);
                } catch (Exception ignored) {
                }
            }
        } catch (SecurityException se) {
            prefs.edit().putBoolean(PREF_EXTERNAL_READY, false).apply();
            updateWorkflowState();
            showSetupDialog(getString(R.string.error_termux_blocked));
        } catch (Exception e) {
            showSetupDialog(getString(R.string.error_launch_termux, e.getMessage()));
        }
    }

    private void inspectScript() {
        ParsedTarget parsed = parseInput(etInput.getText().toString());
        if (parsed.fetchUrl == null) {
            appendLog(getString(R.string.log_inspect_hint));
            return;
        }
        btnInspect.setEnabled(false);
        pbInspect.setVisibility(View.VISIBLE);
        appendLog(getString(R.string.log_fetching, parsed.fetchUrl));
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
                mainHandler.post(() -> {
                    appendLog(getString(R.string.log_preview_start) + body + getString(R.string.log_preview_end));
                    finishInspect();
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    appendLog(getString(R.string.log_fetch_failed, e.getMessage()));
                    finishInspect();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private void finishInspect() {
        btnInspect.setEnabled(true);
        pbInspect.setVisibility(View.GONE);
    }

    private void runLocalAndroidShell() {
        String raw = etInput.getText().toString().trim();
        if (raw.isEmpty()) {
            toast(getString(R.string.toast_need_command));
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
                mainHandler.post(() -> appendLog(getString(R.string.log_local_error, e.getMessage())));
            }
        });
    }

    private void copyPreparedCommand() {
        ParsedTarget parsed = parseInput(etInput.getText().toString());
        if (parsed.command.isEmpty()) {
            toast(getString(R.string.toast_nothing_to_copy));
            return;
        }
        copyText(parsed.command, getString(R.string.toast_command_copied));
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
            btnToggleMode.setText(R.string.action_launcher);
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
            btnToggleMode.setText(R.string.action_web_shell);
        }
    }

    private void copySetupAndOpenTermux() {
        copyText(SETUP_CMD, getString(R.string.toast_setup_copied));
        prefs.edit().putBoolean(PREF_EXTERNAL_READY, true).apply();
        updateWorkflowState();
        Intent launch = getPackageManager().getLaunchIntentForPackage(TERMUX_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } else {
            toast(getString(R.string.toast_install_termux_first));
        }
    }

    // Redmi / POCO phones report manufacturer "Xiaomi". MIUI/HyperOS hides the
    // "Display over other apps" permission under a different name, so these
    // phones get Xiaomi-specific setup wording instead of the stock Android one.
    private static boolean isXiaomi() {
        return "Xiaomi".equalsIgnoreCase(Build.MANUFACTURER);
    }

    private void showSetupDialog(String reason) {
        String body = getString(R.string.setup_dialog_body, SETUP_CMD)
                + (isXiaomi()
                        ? getString(R.string.setup_dialog_note_miui)
                        : getString(R.string.setup_dialog_note_standard))
                + getString(R.string.setup_dialog_fallback);
        String msg = reason != null
                ? getString(R.string.setup_dialog_reason, reason, body)
                : body;

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_setup_title)
                .setMessage(msg)
                .setPositiveButton(R.string.dialog_setup_positive, (d, w) -> copySetupAndOpenTermux())
                .setNeutralButton(R.string.dialog_setup_neutral, (d, w) -> openTermuxFdroid())
                .setNegativeButton(R.string.dialog_close, null)
                .show();
    }

    private void appendLog(String text) {
        if (tvLogEmpty != null) tvLogEmpty.setVisibility(View.GONE);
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
