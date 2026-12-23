package com.arongfly.camera;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.pedro.common.ConnectChecker;
import com.pedro.encoder.input.sources.audio.NoAudioSource;
import com.pedro.rtspserver.RtspServerStream;
import com.pedro.rtspserver.util.RtspServerStreamClient;
import com.serenegiant.widget.AspectRatioSurfaceView;

/**
 * UVC -> local RTSP server. Other software that supports an IP camera/RTSP
 * source can open rtsp://<controller-ip>:8554/ without needing a system virtual
 * camera or root.
 */
public final class RtspServerActivity extends AppCompatActivity implements ConnectChecker {
    private static final String TAG = "ArongRtsp";
    private static final int SERVER_PORT = 8554;

    private AspectRatioSurfaceView mPreview;
    private TextView mStatus;
    private TextView mUrlText;
    private Button mToggleButton;
    private RtspServerStream mStream;
    private boolean mPrepared;
    private boolean mStarting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());
        try {
            mStream = new RtspServerStream(this, SERVER_PORT, this,
                    new ArongUvcSource(), new NoAudioSource());
            RtspServerStreamClient client = mStream.getStreamClient();
            client.setOnlyVideo(true);
            boolean video = mStream.prepareVideo(1280, 720, 2_500_000);
            boolean audio = mStream.prepareAudio(44100, true, 64_000);
            mPrepared = video;
            setStatus(video ? "RTSP 网络摄像头准备中（1280×720，无声音）"
                    : "RTSP 编码器初始化失败");
            if (!audio) Log.w(TAG, "audio encoder not prepared; RTSP video only");
        } catch (RuntimeException e) {
            mPrepared = false;
            setStatus("RTSP 初始化失败：" + e.getMessage());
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
        mStatus.setText("RTSP 准备中…");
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

        mUrlText = new TextView(this);
        mUrlText.setText("点击右侧按钮开启 RTSP 服务");
        mUrlText.setTextColor(Color.WHITE);
        mUrlText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mUrlText.setSingleLine(true);
        mUrlText.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        mUrlText.setTextIsSelectable(true);
        mUrlText.setPadding(dp(12), dp(6), dp(12), dp(6));
        mUrlText.setBackgroundColor(Color.argb(120, 40, 40, 40));
        bottomBar.addView(mUrlText, new LinearLayout.LayoutParams(0, dp(50), 1f));

        mToggleButton = makeButton("开始 RTSP");
        mToggleButton.setOnClickListener(v -> toggleServer());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(dp(180), dp(50));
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

    private void toggleServer() {
        if (mStream == null || !mPrepared) {
            Toast.makeText(this, "RTSP 未初始化", Toast.LENGTH_SHORT).show();
            return;
        }
        if (mStarting || mStream.isStreaming()) {
            mStarting = false;
            try {
                if (mStream.isStreaming()) mStream.stopStream();
            } catch (RuntimeException ignored) {
            }
            setButton(false);
            mUrlText.setText("RTSP 服务已停止");
            setStatus("RTSP 网络摄像头准备中（1280×720，无声音）");
            return;
        }
        mStarting = true;
        setButton(true);
        try {
            mStream.startStream();
            String url = mStream.getStreamClient().getEndPointConnection();
            mUrlText.setText(url);
            setStatus("RTSP 服务已启动");
        } catch (RuntimeException e) {
            mStarting = false;
            setButton(false);
            mUrlText.setText("RTSP 启动失败");
            setStatus("RTSP 启动失败：" + e.getMessage());
            Log.e(TAG, "startStream failed", e);
        }
    }

    private void setButton(boolean running) {
        if (mToggleButton != null) {
            mToggleButton.setText(running ? "停止 RTSP" : "开始 RTSP");
        }
    }

    private void setStatus(String text) {
        if (mStatus != null) mStatus.setText(text);
    }

    private void setStatusOnUiThread(String text) {
        if (isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && isDestroyed())) {
            return;
        }
        runOnUiThread(() -> setStatus(text));
    }

    @Override
    public void onConnectionStarted(String url) {
        setStatusOnUiThread("客户端连接中");
    }

    @Override
    public void onConnectionSuccess() {
        setStatusOnUiThread("客户端已连接");
    }

    @Override
    public void onConnectionFailed(String reason) {
        setStatusOnUiThread("客户端连接失败：" + reason);
    }

    @Override
    public void onDisconnect() {
        setStatusOnUiThread("客户端已断开，RTSP 服务仍在运行");
    }

    @Override
    public void onAuthError() {
        setStatusOnUiThread("RTSP 认证失败");
    }

    @Override
    public void onAuthSuccess() {
        setStatusOnUiThread("RTSP 认证成功");
    }

    @Override
    protected void onStop() {
        super.onStop();
        mStarting = false;
        if (mStream != null) {
            try {
                if (mStream.isStreaming()) mStream.stopStream();
            } catch (RuntimeException ignored) {
            }
        }
        setButton(false);
    }

    @Override
    protected void onDestroy() {
        if (mStream != null) {
            try {
                if (mStream.isOnPreview()) mStream.stopPreview();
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
