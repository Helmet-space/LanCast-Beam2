package com.lancast.screenlink;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.lancast.screenlink.receiver.AspectRatioLayout;
import com.lancast.screenlink.receiver.ReceiverServer;
import com.lancast.screenlink.receiver.VideoDecoder;

/**
 * Receiver UI. The Activity owns the TCP server and decoder; it is intended to stay
 * visible on the old Android 4.2 display while a newer phone casts to it.
 */
public final class MainActivity extends Activity implements ReceiverServer.Listener,
        VideoDecoder.Listener, SurfaceHolder.Callback {
    private static final String PREFS = "lancast";
    private static final String PREF_HELP_SEEN = "help_seen";
    private static final String PREF_LANDSCAPE = "landscape";

    private ReceiverServer server;
    private VideoDecoder decoder;
    private AspectRatioLayout videoContainer;
    private SurfaceView surfaceView;
    private View rootView;
    private View overlay;
    private View emptyState;
    private View statusDot;
    private TextView topStatusView;
    private TextView statusView;
    private TextView statusDetailView;
    private TextView addressView;
    private TextView firstRunHint;
    private Button sendButton;
    private Button restartButton;
    private Button orientationButton;
    private Button helpButton;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsRunnable = new Runnable() {
        @Override
        public void run() {
            hideControls();
        }
    };
    private boolean hasVideo;
    private boolean helpSeen;
    private boolean landscape;
    private int videoWidth;
    private int videoHeight;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        boolean landscapePref = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_LANDSCAPE, false);
        landscape = landscapePref
                || getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (landscapePref) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
        setContentView(R.layout.activity_main);

        rootView = findViewById(R.id.root);
        videoContainer = (AspectRatioLayout) findViewById(R.id.video_container);
        surfaceView = (SurfaceView) findViewById(R.id.video_surface);
        overlay = findViewById(R.id.overlay);
        emptyState = findViewById(R.id.empty_state);
        statusDot = findViewById(R.id.status_dot);
        topStatusView = (TextView) findViewById(R.id.top_status);
        statusView = (TextView) findViewById(R.id.status);
        statusDetailView = (TextView) findViewById(R.id.status_detail);
        addressView = (TextView) findViewById(R.id.address);
        firstRunHint = (TextView) findViewById(R.id.first_run_hint);
        sendButton = (Button) findViewById(R.id.send_button);
        restartButton = (Button) findViewById(R.id.restart_button);
        orientationButton = (Button) findViewById(R.id.orientation_button);
        helpButton = (Button) findViewById(R.id.help_button);

        surfaceView.getHolder().addCallback(this);
        surfaceView.setClickable(true);
        decoder = new VideoDecoder(this);

        rootView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleControls();
            }
        });
        surfaceView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleControls();
            }
        });
        // Consume taps on the card itself so using a button does not dismiss it.
        overlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
            }
        });

        sendButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT < 21) {
                    Toast.makeText(MainActivity.this, R.string.toast_sender_needs_android5,
                            Toast.LENGTH_LONG).show();
                    return;
                }
                // Use a class name instead of SenderActivity.class so the Android 4.2
                // class verifier never tries to resolve the API 21 MediaProjection class.
                Intent sender = new Intent();
                sender.setClassName(getPackageName(),
                        "com.lancast.screenlink.sender.SenderActivity");
                startActivity(sender);
            }
        });
        restartButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartReceiver();
            }
        });
        orientationButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleOrientation();
            }
        });
        updateOrientationButton();
        helpButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHelp();
            }
        });
        firstRunHint.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openHelp();
            }
        });

        helpSeen = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_HELP_SEEN, false);
        firstRunHint.setVisibility(helpSeen ? View.GONE : View.VISIBLE);

        startReceiver();
        enterImmersive();
    }

    private void startReceiver() {
        if (server != null) {
            server.stop();
        }
        statusView.setText(R.string.receiver_starting);
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_waiting, R.drawable.bg_dot_waiting);
        emptyState.setVisibility(View.VISIBLE);
        showControls(false);
        server = new ReceiverServer(this, decoder, this);
        server.start();
    }

    private void restartReceiver() {
        decoder.reset();
        videoWidth = 0;
        videoHeight = 0;
        videoContainer.setAspectRatio(0, 0);
        hasVideo = false;
        startReceiver();
        enterImmersive();
    }

    private void toggleOrientation() {
        landscape = !landscape;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_LANDSCAPE, landscape).apply();
        setRequestedOrientation(landscape
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        updateOrientationButton();
    }

    private void updateOrientationButton() {
        if (orientationButton == null) return;
        orientationButton.setText(landscape
                ? R.string.receiver_portrait : R.string.receiver_landscape);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        updateOrientationButton();
        enterImmersive();
    }

    private void openHelp() {
        helpSeen = true;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_HELP_SEEN, true).apply();
        firstRunHint.setVisibility(View.GONE);
        startActivity(new Intent(this, HelpActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        helpSeen = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_HELP_SEEN, false);
        firstRunHint.setVisibility(helpSeen ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(hideControlsRunnable);
        if (server != null) {
            server.stop();
            server = null;
        }
        if (decoder != null) {
            decoder.release();
            decoder = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    private void enterImmersive() {
        View decor = getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN;
        if (Build.VERSION.SDK_INT >= 19) {
            flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        decor.setSystemUiVisibility(flags);
    }

    private void toggleControls() {
        if (overlay.getVisibility() == View.VISIBLE && hasVideo) {
            hideControls();
        } else {
            showControls(true);
            if (hasVideo) {
                scheduleHide();
            }
        }
    }

    private void showControls(boolean animate) {
        uiHandler.removeCallbacks(hideControlsRunnable);
        overlay.clearAnimation();
        overlay.setAlpha(1f);
        overlay.setVisibility(View.VISIBLE);
        if (animate) {
            AlphaAnimation animation = new AlphaAnimation(0f, 1f);
            animation.setDuration(180);
            overlay.startAnimation(animation);
        }
    }

    private void hideControls() {
        uiHandler.removeCallbacks(hideControlsRunnable);
        if (!hasVideo || overlay.getVisibility() != View.VISIBLE) {
            return;
        }
        AlphaAnimation animation = new AlphaAnimation(1f, 0f);
        animation.setDuration(180);
        animation.setAnimationListener(new Animation.AnimationListener() {
            @Override
            public void onAnimationStart(Animation animation) {
            }

            @Override
            public void onAnimationEnd(Animation animation) {
                if (!hasVideo) {
                    return;
                }
                overlay.setVisibility(View.GONE);
            }

            @Override
            public void onAnimationRepeat(Animation animation) {
            }
        });
        overlay.startAnimation(animation);
    }

    private void scheduleHide() {
        uiHandler.removeCallbacks(hideControlsRunnable);
        if (hasVideo) {
            uiHandler.postDelayed(hideControlsRunnable, 4200);
        }
    }

    private void setTopStatus(int textRes, int dotRes) {
        topStatusView.setText(textRes);
        statusDot.setBackgroundResource(dotRes);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (decoder != null) {
            decoder.setSurface(holder.getSurface());
        }
        if (videoWidth > 0 && videoHeight > 0) {
            videoContainer.setAspectRatio(videoWidth, videoHeight);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (decoder != null) {
            decoder.setSurface(null);
        }
        // Keep the last aspect ratio: a rotation can destroy/recreate the
        // SurfaceView without sending a new VIDEO_CONFIG.
    }

    @Override
    public void onListening(String addresses, int port) {
        statusView.setText(R.string.receiver_waiting);
        statusDetailView.setText(R.string.receiver_keep_awake);
        addressView.setText(addresses);
        setTopStatus(R.string.receiver_top_waiting, R.drawable.bg_dot_waiting);
        emptyState.setVisibility(View.VISIBLE);
        hasVideo = false;
        showControls(false);
        firstRunHint.setVisibility(helpSeen ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onClientConnected(String senderName) {
        statusView.setText(getString(R.string.receiver_connected, senderName));
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_live, R.drawable.bg_dot_live);
        emptyState.setVisibility(View.GONE);
        firstRunHint.setVisibility(View.GONE);
        hasVideo = true;
        showControls(true);
        scheduleHide();
    }

    @Override
    public void onClientDisconnected() {
        statusView.setText(R.string.receiver_disconnected);
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_waiting, R.drawable.bg_dot_waiting);
        emptyState.setVisibility(View.VISIBLE);
        hasVideo = false;
        videoWidth = 0;
        videoHeight = 0;
        showControls(false);
        videoContainer.setAspectRatio(0, 0);
        firstRunHint.setVisibility(helpSeen ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onError(String message) {
        statusView.setText(getString(R.string.receiver_error, message));
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_error, R.drawable.bg_dot_error);
        emptyState.setVisibility(View.VISIBLE);
        hasVideo = false;
        showControls(false);
    }

    @Override
    public void onVideoSize(int width, int height) {
        videoWidth = width;
        videoHeight = height;
        videoContainer.setAspectRatio(width, height);
        statusView.setText(getString(R.string.receiver_receiving, width, height));
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_receiving, R.drawable.bg_dot_live);
        emptyState.setVisibility(View.GONE);
        firstRunHint.setVisibility(View.GONE);
        hasVideo = true;
        scheduleHide();
    }

    @Override
    public void onDecoderError(String message) {
        statusView.setText(getString(R.string.receiver_error, message));
        statusDetailView.setText(R.string.receiver_keep_awake);
        setTopStatus(R.string.receiver_top_error, R.drawable.bg_dot_error);
        hasVideo = false;
        showControls(true);
    }
}
