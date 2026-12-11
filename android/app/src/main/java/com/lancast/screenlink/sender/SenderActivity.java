package com.lancast.screenlink.sender;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.lancast.screenlink.HelpActivity;
import com.lancast.screenlink.R;
import com.lancast.screenlink.protocol.Protocol;

import java.util.ArrayList;
import java.util.List;

/** Android 14 sender UI: choose receiver, then request MediaProjection consent. */
@TargetApi(21)
public final class SenderActivity extends Activity {
    private static final int REQ_CAPTURE = 1001;
    private static final int REQ_PERMISSIONS = 1002;
    private static final String PREFS = "lancast";
    private static final String PREF_HOST = "last_host";
    private static final String PREF_PORT = "last_port";

    private EditText hostInput;
    private EditText portInput;
    private Button scanButton;
    private Button startButton;
    private Button stopButton;
    private TextView statusView;
    private TextView scanStateView;
    private TextView deviceEmptyView;
    private LinearLayout deviceListContainer;
    private TextView heroStatusView;
    private View heroDot;
    private View statusDot;
    private TextView step1Number;
    private TextView step2Number;
    private TextView step3Number;

    private final List<DiscoveryClient.Device> devices = new ArrayList<DiscoveryClient.Device>();
    private final List<View> deviceRows = new ArrayList<View>();
    private DiscoveryClient discovery;
    private boolean pendingCapture;
    private boolean receiverRegistered;
    private String currentState = "";

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            applyState(intent.getStringExtra(CaptureService.EXTRA_STATE),
                    intent.getStringExtra(CaptureService.EXTRA_MESSAGE));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sender);

        hostInput = (EditText) findViewById(R.id.host_input);
        portInput = (EditText) findViewById(R.id.port_input);
        scanButton = (Button) findViewById(R.id.scan_button);
        startButton = (Button) findViewById(R.id.start_button);
        stopButton = (Button) findViewById(R.id.stop_button);
        statusView = (TextView) findViewById(R.id.sender_status);
        scanStateView = (TextView) findViewById(R.id.scan_state);
        deviceEmptyView = (TextView) findViewById(R.id.device_empty);
        deviceListContainer = (LinearLayout) findViewById(R.id.device_list_container);
        heroStatusView = (TextView) findViewById(R.id.hero_status);
        heroDot = findViewById(R.id.hero_dot);
        statusDot = findViewById(R.id.status_dot);
        step1Number = (TextView) findViewById(R.id.step1_number);
        step2Number = (TextView) findViewById(R.id.step2_number);
        step3Number = (TextView) findViewById(R.id.step3_number);

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        hostInput.setText(prefs.getString(PREF_HOST, ""));
        portInput.setText(String.valueOf(prefs.getInt(PREF_PORT, Protocol.DEFAULT_STREAM_PORT)));

        findViewById(R.id.back_button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.help_button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHelp();
            }
        });
        findViewById(R.id.help_banner).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHelp();
            }
        });

        if (Build.VERSION.SDK_INT < 21) {
            hostInput.setEnabled(false);
            portInput.setEnabled(false);
            scanButton.setEnabled(false);
            startButton.setEnabled(false);
            statusView.setText("本機是 Android " + Build.VERSION.RELEASE
                    + "，只能作為接收端；發送端需要 Android 5.0 以上（建議 Android 14）。");
            updateSteps();
            return;
        }

        scanButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleDiscovery();
            }
        });
        startButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                beginCaptureFlow();
            }
        });
        stopButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent stop = new Intent(SenderActivity.this, CaptureService.class);
                stop.setAction(CaptureService.ACTION_STOP);
                startService(stop);
                statusView.setText("正在停止投屏…");
            }
        });
        hostInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateSteps();
            }
        });

        statusView.setText(R.string.sender_status_initial);
        updateSteps();
        updateButtons(CaptureService.isRunning());
    }

    private void openHelp() {
        startActivity(new Intent(this, HelpActivity.class));
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override
    protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(CaptureService.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(stateReceiver, filter);
            }
            receiverRegistered = true;
        }
        if (CaptureService.isRunning()) {
            applyState(CaptureService.STATE_STREAMING,
                    getString(R.string.sender_status_running));
        } else {
            updateButtons(false);
            if (CaptureService.STATE_CONNECTING.equals(currentState)
                    || CaptureService.STATE_STREAMING.equals(currentState)) {
                applyState(CaptureService.STATE_STOPPED,
                        getString(R.string.sender_hero_stopped));
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (receiverRegistered) {
            try {
                unregisterReceiver(stateReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
        stopDiscovery();
    }

    @Override
    protected void onDestroy() {
        stopDiscovery();
        super.onDestroy();
    }

    private void applyState(String state, String message) {
        currentState = state == null ? "" : state;
        if (message != null) {
            statusView.setText(message);
        }
        boolean active = CaptureService.STATE_CONNECTING.equals(currentState)
                || CaptureService.STATE_STREAMING.equals(currentState);
        updateButtons(active);

        if (CaptureService.STATE_STREAMING.equals(currentState)) {
            heroStatusView.setText(R.string.sender_hero_streaming);
            heroDot.setBackgroundResource(R.drawable.bg_dot_live);
            statusDot.setBackgroundResource(R.drawable.bg_dot_live);
        } else if (CaptureService.STATE_CONNECTING.equals(currentState)) {
            heroStatusView.setText(R.string.sender_hero_connecting);
            heroDot.setBackgroundResource(R.drawable.bg_dot_waiting);
            statusDot.setBackgroundResource(R.drawable.bg_dot_waiting);
        } else if (CaptureService.STATE_ERROR.equals(currentState)) {
            heroStatusView.setText(R.string.sender_hero_error);
            heroDot.setBackgroundResource(R.drawable.bg_dot_error);
            statusDot.setBackgroundResource(R.drawable.bg_dot_error);
        } else if (CaptureService.STATE_STOPPED.equals(currentState)) {
            heroStatusView.setText(R.string.sender_hero_stopped);
            heroDot.setBackgroundResource(R.drawable.bg_dot_idle);
            statusDot.setBackgroundResource(R.drawable.bg_dot_idle);
        } else {
            heroStatusView.setText(R.string.sender_hero_ready);
            heroDot.setBackgroundResource(R.drawable.bg_dot_idle);
            statusDot.setBackgroundResource(R.drawable.bg_dot_idle);
        }
        updateSteps();
    }

    private void updateButtons(boolean active) {
        startButton.setEnabled(!active);
        stopButton.setVisibility(active ? View.VISIBLE : View.GONE);
        scanButton.setEnabled(!active);
        hostInput.setEnabled(!active);
        portInput.setEnabled(!active);
    }

    private void updateSteps() {
        boolean hostReady = hostInput.getText().toString().trim().length() > 0;
        boolean streaming = CaptureService.STATE_STREAMING.equals(currentState);
        setStep(step1Number, "✓", R.drawable.bg_step_done, R.color.lc_white);
        setStep(step2Number, hostReady ? "✓" : "2",
                hostReady ? R.drawable.bg_step_done : R.drawable.bg_step_active,
                hostReady ? R.color.lc_white : R.color.lc_white);
        if (streaming) {
            setStep(step3Number, "✓", R.drawable.bg_step_done, R.color.lc_white);
        } else if (hostReady) {
            setStep(step3Number, "3", R.drawable.bg_step_active, R.color.lc_white);
        } else {
            setStep(step3Number, "3", R.drawable.bg_step_idle, R.color.lc_text_muted);
        }
    }

    private void setStep(TextView view, String text, int backgroundRes, int colorRes) {
        view.setText(text);
        view.setBackgroundResource(backgroundRes);
        view.setTextColor(getResources().getColor(colorRes));
    }

    private void toggleDiscovery() {
        if (discovery != null) {
            stopDiscovery();
            return;
        }
        devices.clear();
        deviceRows.clear();
        deviceListContainer.removeAllViews();
        deviceListContainer.setVisibility(View.GONE);
        deviceEmptyView.setVisibility(View.VISIBLE);
        deviceEmptyView.setText(R.string.scan_searching);
        scanStateView.setText(R.string.scan_searching);
        scanButton.setText(R.string.stop_scanning);
        statusView.setText("正在搜尋同一局域網內的接收端…");
        discovery = new DiscoveryClient();
        discovery.start(new DiscoveryClient.Callback() {
            @Override
            public void onDevice(DiscoveryClient.Device device) {
                for (DiscoveryClient.Device existing : devices) {
                    if (existing.host.equals(device.host) && existing.port == device.port) {
                        return;
                    }
                }
                devices.add(device);
                addDeviceRow(device);
                deviceEmptyView.setVisibility(View.GONE);
                deviceListContainer.setVisibility(View.VISIBLE);
                scanStateView.setText(getString(R.string.scan_found, devices.size()));
                statusView.setText("找到 " + devices.size() + " 台接收端，點選後開始投屏。");
            }

            @Override
            public void onError(String message) {
                statusView.setText(message + "。也可以手動輸入 IP。");
                scanStateView.setText(R.string.scan_none);
            }
        });
    }

    private void addDeviceRow(final DiscoveryClient.Device device) {
        final View row = getLayoutInflater().inflate(R.layout.item_device,
                deviceListContainer, false);
        ((TextView) row.findViewById(R.id.device_name)).setText(device.name);
        ((TextView) row.findViewById(R.id.device_detail)).setText(
                getString(R.string.device_detail_format, device.host, device.port,
                        device.width, device.height));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hostInput.setText(device.host);
                portInput.setText(String.valueOf(device.port));
                for (View other : deviceRows) {
                    other.setSelected(other == row);
                }
                statusView.setText(getString(R.string.device_selected, device.name));
                scanStateView.setText(getString(R.string.scan_found, devices.size()));
                updateSteps();
            }
        });
        deviceRows.add(row);
        deviceListContainer.addView(row);
    }

    private void stopDiscovery() {
        if (discovery != null) {
            discovery.stop();
            discovery = null;
        }
        if (scanButton != null) {
            scanButton.setText(R.string.scan_receivers);
        }
        if (scanStateView != null) {
            if (devices.isEmpty()) {
                scanStateView.setText(R.string.scan_idle);
            } else {
                scanStateView.setText(getString(R.string.scan_found, devices.size()));
            }
        }
        if (deviceEmptyView != null && devices.isEmpty()) {
            deviceEmptyView.setVisibility(View.VISIBLE);
            deviceEmptyView.setText(R.string.device_list_empty);
        }
    }

    private void beginCaptureFlow() {
        if (Build.VERSION.SDK_INT < 21) {
            return;
        }
        final String host = hostInput.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (Throwable t) {
            port = -1;
        }
        if (host.length() == 0) {
            statusView.setText("請先輸入接收端 IP 位址。");
            hostInput.requestFocus();
            return;
        }
        if (port <= 0 || port > 65535) {
            statusView.setText("連接埠無效，預設是 " + Protocol.DEFAULT_STREAM_PORT + "。");
            portInput.requestFocus();
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.edit().putString(PREF_HOST, host).putInt(PREF_PORT, port).apply();

        List<String> missing = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            pendingCapture = true;
            if (Build.VERSION.SDK_INT >= 23) {
                requestPermissions(missing.toArray(new String[missing.size()]), REQ_PERMISSIONS);
            } else {
                launchProjection(host, port);
            }
            return;
        }
        launchProjection(host, port);
    }

    private void launchProjection(String host, int port) {
        if (Build.VERSION.SDK_INT < 21) {
            return;
        }
        MediaProjectionManager manager = (MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            statusView.setText("本機不支援 MediaProjection。");
            return;
        }
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE);
            statusView.setText("請在系統彈窗中允許螢幕錄製。");
        } catch (Throwable t) {
            statusView.setText("無法請求螢幕錄製權限: " + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE) {
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            statusView.setText("已取消螢幕錄製授權。");
            return;
        }
        String host = hostInput.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (Throwable t) {
            port = Protocol.DEFAULT_STREAM_PORT;
        }
        Intent service = new Intent(this, CaptureService.class);
        service.setAction(CaptureService.ACTION_START);
        service.putExtra(CaptureService.EXTRA_HOST, host);
        service.putExtra(CaptureService.EXTRA_PORT, port);
        service.putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode);
        service.putExtra(CaptureService.EXTRA_RESULT_DATA, data);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(service);
            } else {
                startService(service);
            }
            applyState(CaptureService.STATE_CONNECTING, "已授權，正在連線 " + host + ":" + port + "…");
        } catch (Throwable t) {
            statusView.setText("無法啟動投屏服務: " + t.getMessage());
            updateButtons(false);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            boolean shouldStart = pendingCapture;
            pendingCapture = false;
            if (shouldStart) {
                String host = hostInput.getText().toString().trim();
                int port;
                try {
                    port = Integer.parseInt(portInput.getText().toString().trim());
                } catch (Throwable t) {
                    port = Protocol.DEFAULT_STREAM_PORT;
                }
                launchProjection(host, port);
            }
        }
    }
}
