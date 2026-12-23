package com.arongfly.camera;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.pedro.common.ConnectChecker;
import com.pedro.encoder.input.sources.audio.NoAudioSource;
import com.pedro.library.generic.GenericStream;
import com.serenegiant.widget.AspectRatioSurfaceView;

/**
 * Direct UVC -> RTMP/RTSP/SRT push screen. Uses RootEncoder's CameraUvcSource so
 * the outgoing stream contains the capture card image without screen overlays.
 */
public final class PushActivity extends AppCompatActivity implements ConnectChecker {
    private static final String TAG = "ArongPush";

    private AspectRatioSurfaceView mPreview;
    private EditText mUrlInput;
    private Button mToggleButton;
    private TextView mStatus;
    private GenericStream mStream;
    private boolean mPrepared;
    private boolean mStarting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());

        try {
            mStream = new GenericStream(this, this, new ArongUvcSource(), new NoAudioSource());
            boolean video = mStream.prepareVideo(1280, 720, 2_500_000);
            boolean audio = mStream.prepareAudio(44100, true, 64_000);
            mPrepared = video;
            setStatus(video ? "UVC 推流准备中（视频 1280×720，无声音）"
                    : "推流编码器初始化失败");
            if (!audio) {
                Log.w(TAG, "audio encoder not prepared; streaming video only");
            }
        } catch (RuntimeException e) {
            mPrepared = false;
            setStatus("推流初始化失败：" + e.getMessage());
            Log.e(TAG, "prepare failed", e);
        }
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        mPreview = new AspectRatioSurfaceView(this);
        mPreview.setAspectRatio(16, 9);
        mPreview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(@NonNull SurfaceHolder holder) {
                startPreviewSafely();
            }

            @Override
            public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
            }

            @Override
            public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
                if (mStream != null && mStream.isOnPreview()) {
                    try {
                        mStream.stopPreview();
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        });
        root.addView(mPreview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.argb(170, 0, 0, 0));
        topBar.setPadding(dp(12), dp(6), dp(12), dp(6));

        mStatus = new TextView(this);
        mStatus.setText("推流准备中…");
        mStatus.setTextColor(Color.WHITE);
        mStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mStatus.setSingleLine(true);
        mStatus.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        topBar.addView(mStatus, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button back = makeButton("返回");
        back.setOnClickListener(v -> finish());
        topBar.addView(back, new LinearLayout.LayoutParams(dp(96), dp(42)));

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackgroundColor(Color.argb(180, 0, 0, 0));
        bottomBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        mUrlInput = new EditText(this);
        mUrlInput.setHint("rtmp://、rtsp:// 或 srt:// 推流地址");
        mUrlInput.setHintTextColor(Color.GRAY);
        mUrlInput.setTextColor(Color.WHITE);
        mUrlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mUrlInput.setSingleLine(true);
        mUrlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        mUrlInput.setBackgroundColor(Color.argb(120, 40, 40, 40));
        mUrlInput.setPadding(dp(12), dp(6), dp(12), dp(6));
        bottomBar.addView(mUrlInput, new LinearLayout.LayoutParams(0, dp(50), 1f));

        mToggleButton = makeButton("开始推流");
        mToggleButton.setOnClickListener(v -> toggleStream());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(dp(160), dp(50));
        btnLp.leftMargin = dp(10);
        bottomBar.addView(mToggleButton, btnLp);

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomLp.gravity = Gravity.BOTTOM;
        root.addView(bottomBar, bottomLp);

        return root;
    }

    private void startPreviewSafely() {
        if (mStream == null || !mPrepared || mStream.isOnPreview()) return;
        if (!mPreview.getHolder().getSurface().isValid()) return;
        try {
            mStream.startPreview(mPreview);
        } catch (RuntimeException e) {
            Log.e(TAG, "startPreview failed", e);
            setStatus("无法打开 UVC 采集卡：" + e.getMessage());
        }
    }

    private void toggleStream() {
        if (mStream == null || !mPrepared) {
            Toast.makeText(this, "推流未初始化", Toast.LENGTH_SHORT).show();
            return;
        }
        if (mStarting || mStream.isStreaming()) {
            mStarting = false;
            try {
                if (mStream.isStreaming()) mStream.stopStream();
            } catch (RuntimeException e) {
                Log.w(TAG, "stopStream failed", e);
            }
            setButton(false);
            setStatus("推流已停止");
            return;
        }
        String url = mUrlInput.getText().toString().trim();
        if (url.isEmpty()) {
            Toast.makeText(this, "请输入推流地址", Toast.LENGTH_SHORT).show();
            return;
        }
        String lower = url.toLowerCase();
        if (!lower.startsWith("rtmp://") && !lower.startsWith("rtmps://")
                && !lower.startsWith("rtsp://") && !lower.startsWith("rtsps://")
                && !lower.startsWith("srt://")) {
            Toast.makeText(this, "地址需以 rtmp/rtsp/srt:// 开头", Toast.LENGTH_SHORT).show();
            return;
        }
        mStarting = true;
        setButton(true);
        setStatus("正在连接 " + url);
        try {
            mStream.startStream(url);
        } catch (RuntimeException e) {
            mStarting = false;
            setButton(false);
            setStatus("启动推流失败：" + e.getMessage());
            Log.e(TAG, "startStream failed", e);
        }
    }

    private void setButton(boolean streaming) {
        if (mToggleButton != null) {
            mToggleButton.setText(streaming ? "停止推流" : "开始推流");
        }
    }

    private void setStatus(String text) {
        if (mStatus != null) {
            mStatus.setText(text);
        }
    }

    private void setStatusOnUiThread(String text) {
        if (isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed())) {
            return;
        }
        runOnUiThread(() -> setStatus(text));
    }

    @Override
    public void onConnectionStarted(String url) {
        setStatusOnUiThread("正在连接 " + url);
    }

    @Override
    public void onConnectionSuccess() {
        runOnUiThread(() -> {
            mStarting = false;
            setButton(true);
            setStatus("推流成功");
        });
    }

    @Override
    public void onConnectionFailed(String reason) {
        mStarting = false;
        runOnUiThread(() -> {
            if (mStream != null && mStream.isStreaming()) {
                try {
                    mStream.stopStream();
                } catch (RuntimeException ignored) {
                }
            }
            setButton(false);
            setStatus("推流失败：" + reason);
        });
    }

    @Override
    public void onDisconnect() {
        mStarting = false;
        runOnUiThread(() -> {
            setButton(false);
            setStatus("连接已断开");
        });
    }

    @Override
    public void onAuthError() {
        mStarting = false;
        runOnUiThread(() -> {
            if (mStream != null && mStream.isStreaming()) {
                try {
                    mStream.stopStream();
                } catch (RuntimeException ignored) {
                }
            }
            setButton(false);
            setStatus("推流认证失败");
        });
    }

    @Override
    public void onAuthSuccess() {
        setStatusOnUiThread("认证成功");
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mStream != null) {
            try {
                if (mStream.isStreaming()) {
                    mStream.stopStream();
                }
            } catch (RuntimeException ignored) {
            }
        }
        mStarting = false;
        setButton(false);
    }

    @Override
    protected void onDestroy() {
        if (mStream != null) {
            try {
                if (mStream.isOnPreview()) {
                    mStream.stopPreview();
                }
            } catch (RuntimeException ignored) {
            }
            try {
                mStream.release();
            } catch (RuntimeException ignored) {
            }
            mStream = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.argb(150, 60, 60, 60));
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
