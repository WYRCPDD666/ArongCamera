package com.arongfly.camera;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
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
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import com.herohan.uvcapp.CameraHelper;
import com.herohan.uvcapp.ICameraHelper;
import com.herohan.uvcapp.ImageCapture;
import com.herohan.uvcapp.VideoCapture;
import com.herohan.uvcapp.VideoCaptureConfig;
import com.serenegiant.usb.Size;
import com.serenegiant.usb.UVCControl;
import com.serenegiant.usb.UVCCamera;
import com.serenegiant.widget.AspectRatioSurfaceView;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Standalone UVC camera monitor for DJI RC Plus 2 / TKPL2.
 * Uses the Apache-2.0 UVCAndroid library and supports any standard UVC capture device.
 */
public final class MainActivity extends AppCompatActivity {
    private static final int REQUEST_PERMISSIONS = 1001;

    private FrameLayout mRoot;
    private AspectRatioSurfaceView mCameraView;
    private TextView mStatus;
    private LinearLayout mTopBar;
    private LinearLayout mBottomBar;
    private Button mDeviceButton;
    private Button mNetworkButton;
    private Button mRecordButton;
    private Button mShowControlsButton;
    private boolean mControlsVisible = true;
    private boolean mPermissionRequested;
    private boolean mRecording;
    private String mSelectedDeviceName;

    private static final int STREAM_PORT = 8080;
    private static final long STREAM_INTERVAL_MS = 200L;
    private volatile boolean mHttpStreaming;
    private ServerSocket mHttpServer;
    private Thread mHttpThread;
    private final Handler mStreamHandler = new Handler(Looper.getMainLooper());
    private final AtomicReference<byte[]> mStreamJpeg = new AtomicReference<>();
    private final AtomicLong mStreamVersion = new AtomicLong();
    private final AtomicInteger mStreamClients = new AtomicInteger();
    private final AtomicBoolean mStreamCaptureBusy = new AtomicBoolean(false);

    private ICameraHelper mCameraHelper;

    private final ICameraHelper.StateCallback mCameraState = new ICameraHelper.StateCallback() {
        @Override
        public void onAttach(UsbDevice device) {
            final UsbDevice d = device;
            runOnUiThread(() -> {
                if (!isUvcDevice(d)) return;
                if (mCameraHelper == null) return;
                if (mSelectedDeviceName == null && !mCameraHelper.isCameraOpened()) {
                    mSelectedDeviceName = d.getDeviceName();
                    mCameraHelper.selectDevice(d);
                }
            });
        }

        @Override
        public void onDeviceOpen(UsbDevice device, boolean isFirstOpen) {
            final UsbDevice d = device;
            runOnUiThread(() -> {
                if (mCameraHelper == null) return;
                mSelectedDeviceName = d.getDeviceName();
                mCameraHelper.openCamera();
            });
        }

        @Override
        public void onCameraOpen(UsbDevice device) {
            final UsbDevice d = device;
            runOnUiThread(() -> {
                if (mCameraHelper == null) return;
                mSelectedDeviceName = d.getDeviceName();
                mCameraHelper.startPreview();
                Size size = mCameraHelper.getPreviewSize();
                if (size != null) {
                    mCameraView.setAspectRatio(size.width, size.height);
                }
                SurfaceHolder holder = mCameraView.getHolder();
                android.view.Surface surface = holder.getSurface();
                Log.d("ArongCamera", "onCameraOpen view=" + mCameraView.getWidth() + "x"
                        + mCameraView.getHeight() + " surfaceValid=" + surface.isValid());
                if (surface.isValid()) {
                    mCameraHelper.addSurface(surface, false);
                }
                mRecordButton.setEnabled(true);
                setStatus(deviceName(d) + "  已连接");
            });
        }

        @Override
        public void onCameraClose(UsbDevice device) {
            runOnUiThread(() -> {
                mRecording = false;
                mRecordButton.setText("录像");
                if (mCameraHelper != null) {
                    try {
                        mCameraHelper.removeSurface(mCameraView.getHolder().getSurface());
                    } catch (RuntimeException ignored) {
                    }
                }
            });
        }

        @Override
        public void onDeviceClose(UsbDevice device) {
        }

        @Override
        public void onDetach(UsbDevice device) {
            final UsbDevice d = device;
            runOnUiThread(() -> {
                if (TextUtils.equals(mSelectedDeviceName, d.getDeviceName())) {
                    mSelectedDeviceName = null;
                }
                mRecording = false;
                mRecordButton.setText("录像");
                setStatus("请插入 USB 采集卡");
            });
        }

        @Override
        public void onCancel(UsbDevice device) {
            runOnUiThread(() -> setStatus("USB 访问权限未授权"));
        }

        @Override
        public void onError(UsbDevice device, com.herohan.uvcapp.CameraException e) {
            runOnUiThread(() -> {
                setStatus("相机打开失败");
                Toast.makeText(MainActivity.this,
                        "相机打开失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            });
        }
    };

    private final SurfaceHolder.Callback mSurfaceCallback = new SurfaceHolder.Callback() {
        @Override
        public void surfaceCreated(@NonNull SurfaceHolder holder) {
            Log.d("ArongCamera", "surfaceCreated helper=" + (mCameraHelper != null)
                    + " valid=" + holder.getSurface().isValid());
            if (mCameraHelper != null) {
                try {
                    mCameraHelper.addSurface(holder.getSurface(), false);
                } catch (RuntimeException ignored) {
                }
            }
        }

        @Override
        public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
        }

        @Override
        public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
            Log.d("ArongCamera", "surfaceDestroyed helper=" + (mCameraHelper != null));
            if (mCameraHelper != null) {
                try {
                    mCameraHelper.removeSurface(holder.getSurface());
                } catch (RuntimeException ignored) {
                }
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());

        mCameraView.getHolder().addCallback(mSurfaceCallback);
        applyImmersive();
        requestPermissionsIfNeeded();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (hasCameraPermission()) {
            initCameraHelperIfNeeded();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopNetworkStream(false);
        releaseCamera();
    }

    /**
     * Release the UVC device. Used both when the activity leaves the foreground
     * and when handing the card to the push screen.
     */
    private void releaseCamera() {
        if (mCameraHelper != null) {
            try {
                if (mCameraHelper.isRecording()) {
                    mCameraHelper.stopRecording();
                }
                try {
                    mCameraHelper.removeSurface(mCameraView.getHolder().getSurface());
                } catch (RuntimeException ignored) {
                }
                mCameraHelper.release();
            } catch (RuntimeException ignored) {
            }
            mCameraHelper = null;
        }
        // A new helper will be created on the next onStart; it must auto-select
        // the capture card again.
        mSelectedDeviceName = null;
        mRecording = false;
        if (mRecordButton != null) {
            mRecordButton.setText("录像");
            mRecordButton.setEnabled(false);
        }
    }

    private void openPushActivity() {
        stopNetworkStream(false);
        releaseCamera();
        startActivity(new Intent(this, PushActivity.class));
    }

    private void openRtspActivity() {
        stopNetworkStream(false);
        releaseCamera();
        startActivity(new Intent(this, RtspServerActivity.class));
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override
    public void onBackPressed() {
        if (!mControlsVisible) {
            setControlsVisible(true);
            return;
        }
        super.onBackPressed();
    }

    private View buildUi() {
        mRoot = new FrameLayout(this);
        mRoot.setBackgroundColor(Color.BLACK);

        mCameraView = new AspectRatioSurfaceView(this);
        mCameraView.setAspectRatio(16, 9);
        mRoot.addView(mCameraView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        mTopBar = new LinearLayout(this);
        mTopBar.setOrientation(LinearLayout.HORIZONTAL);
        mTopBar.setGravity(Gravity.CENTER_VERTICAL);
        mTopBar.setBackgroundColor(Color.argb(150, 0, 0, 0));
        mTopBar.setPadding(dp(12), dp(6), dp(12), dp(6));

        mStatus = new TextView(this);
        mStatus.setText("正在寻找 USB 采集卡…");
        mStatus.setTextColor(Color.WHITE);
        mStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mStatus.setSingleLine(true);
        mStatus.setEllipsize(TextUtils.TruncateAt.END);
        mTopBar.addView(mStatus, new LinearLayout.LayoutParams(0, dp(42), 1f));

        mDeviceButton = makeButton("设备");
        mDeviceButton.setOnClickListener(v -> showDeviceDialog());
        mTopBar.addView(mDeviceButton, new LinearLayout.LayoutParams(dp(76), dp(42)));

        mNetworkButton = makeButton("图传");
        mNetworkButton.setOnClickListener(v -> toggleNetworkStream());
        LinearLayout.LayoutParams netLp = new LinearLayout.LayoutParams(dp(88), dp(42));
        netLp.leftMargin = dp(6);
        mTopBar.addView(mNetworkButton, netLp);

        Button rtsp = makeButton("RTSP");
        rtsp.setOnClickListener(v -> openRtspActivity());
        LinearLayout.LayoutParams rtspLp = new LinearLayout.LayoutParams(dp(76), dp(42));
        rtspLp.leftMargin = dp(6);
        mTopBar.addView(rtsp, rtspLp);

        Button close = makeButton("退出");
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(76), dp(42));
        closeLp.leftMargin = dp(6);
        mTopBar.addView(close, closeLp);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        mRoot.addView(mTopBar, topLp);

        mBottomBar = new LinearLayout(this);
        mBottomBar.setOrientation(LinearLayout.HORIZONTAL);
        mBottomBar.setGravity(Gravity.CENTER_VERTICAL);
        mBottomBar.setBackgroundColor(Color.argb(150, 0, 0, 0));
        mBottomBar.setPadding(dp(8), dp(6), dp(8), dp(8));

        Button format = makeBottomButton("分辨率", v -> showFormatDialog());
        mBottomBar.addView(format, weightParams());

        Button adjust = makeBottomButton("调节", v -> showCameraControls());
        mBottomBar.addView(adjust, weightParams());

        Button photo = makeBottomButton("拍照", v -> takePicture());
        mBottomBar.addView(photo, weightParams());

        mRecordButton = makeBottomButton("录像", v -> toggleRecording());
        mRecordButton.setEnabled(false);
        mBottomBar.addView(mRecordButton, weightParams());

        Button fullscreen = makeBottomButton("全屏", v -> setControlsVisible(false));
        mBottomBar.addView(fullscreen, weightParams());

        Button push = makeBottomButton("推流", v -> openPushActivity());
        mBottomBar.addView(push, weightParams());

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomLp.gravity = Gravity.BOTTOM;
        mRoot.addView(mBottomBar, bottomLp);

        mShowControlsButton = makeButton("显示控制");
        mShowControlsButton.setOnClickListener(v -> setControlsVisible(true));
        mShowControlsButton.setVisibility(View.GONE);
        FrameLayout.LayoutParams showLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        showLp.gravity = Gravity.TOP | Gravity.START;
        showLp.leftMargin = dp(12);
        showLp.topMargin = dp(12);
        mRoot.addView(mShowControlsButton, showLp);

        return mRoot;
    }

    private LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        return lp;
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.argb(80, 0, 0, 0));
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    private Button makeBottomButton(String text, View.OnClickListener l) {
        Button b = makeButton(text);
        b.setOnClickListener(l);
        return b;
    }

    private void setControlsVisible(boolean visible) {
        mControlsVisible = visible;
        mTopBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        mBottomBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        mShowControlsButton.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void requestPermissionsIfNeeded() {
        List<String> need = new ArrayList<>();
        if (!hasCameraPermission()) need.add(Manifest.permission.CAMERA);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (need.isEmpty()) return;
        mPermissionRequested = true;
        ActivityCompat.requestPermissions(this, need.toArray(new String[0]), REQUEST_PERMISSIONS);
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAudioPermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS) return;
        if (hasCameraPermission()) {
            initCameraHelperIfNeeded();
            if (!hasAudioPermission()) {
                Toast.makeText(this, "未授予麦克风权限，录像将没有声音",
                        Toast.LENGTH_LONG).show();
            }
        } else {
            setStatus("需要相机权限才能打开 USB 采集卡");
            new AlertDialog.Builder(this)
                    .setTitle("需要相机权限")
                    .setMessage("UVC 采集卡需要使用相机权限。请在系统设置中授予权限后重试。")
                    .setPositiveButton("知道了", (d, w) -> finish())
                    .setCancelable(false)
                    .show();
        }
    }

    private void initCameraHelperIfNeeded() {
        if (mCameraHelper != null || !hasCameraPermission()) return;
        mSelectedDeviceName = null;
        mCameraHelper = new CameraHelper();
        if (!hasAudioPermission()) {
            VideoCaptureConfig config = mCameraHelper.getVideoCaptureConfig();
            config.setAudioCaptureEnable(false);
            mCameraHelper.setVideoCaptureConfig(config);
        }
        mCameraHelper.setStateCallback(mCameraState);
        setStatus("正在寻找 USB 采集卡…");
    }

    private boolean isUvcDevice(UsbDevice device) {
        if (device == null) return false;
        if (device.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            if (device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) {
                return true;
            }
        }
        return false;
    }

    private String deviceName(UsbDevice d) {
        String product = d.getProductName();
        String manufacturer = d.getManufacturerName();
        if (TextUtils.isEmpty(product)) product = String.format(Locale.US, "%04x:%04x",
                d.getVendorId(), d.getProductId());
        if (TextUtils.isEmpty(manufacturer)) return product;
        return manufacturer + " " + product;
    }

    private void setStatus(String text) {
        if (mStatus != null) mStatus.setText(text);
    }

    private void showDeviceDialog() {
        if (mCameraHelper == null) {
            Toast.makeText(this, "相机未初始化", Toast.LENGTH_SHORT).show();
            return;
        }
        List<UsbDevice> devices = mCameraHelper.getDeviceList();
        if (devices == null) devices = new ArrayList<>();
        final List<UsbDevice> uvcDevices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        for (UsbDevice d : devices) {
            if (!isUvcDevice(d)) continue;
            uvcDevices.add(d);
            labels.add(deviceName(d) + "\n" + String.format(Locale.US, "%04x:%04x",
                    d.getVendorId(), d.getProductId()));
        }
        if (uvcDevices.isEmpty()) {
            Toast.makeText(this, "没有找到 UVC 采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择采集卡")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    UsbDevice d = uvcDevices.get(which);
                    if (mCameraHelper == null) return;
                    try {
                        if (mCameraHelper.isCameraOpened()) mCameraHelper.closeCamera();
                    } catch (RuntimeException ignored) {
                    }
                    mSelectedDeviceName = d.getDeviceName();
                    mCameraHelper.selectDevice(d);
                    setStatus("正在打开 " + deviceName(d) + "…");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showFormatDialog() {
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) {
            Toast.makeText(this, "请先连接并打开采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Size> supported = mCameraHelper.getSupportedSizeList();
        if (supported == null || supported.isEmpty()) {
            Toast.makeText(this, "正在读取支持的分辨率，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        final Map<String, Size> unique = new LinkedHashMap<>();
        for (Size s : supported) {
            String type = formatName(s.type);
            if (type == null) continue;
            String key = s.type + ":" + s.width + "x" + s.height + "@" + s.fps;
            if (!unique.containsKey(key)) unique.put(key, s);
        }
        if (unique.isEmpty()) {
            Toast.makeText(this, "没有找到可用的视频格式", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<Size> sizes = new ArrayList<>(unique.values());
        final List<String> labels = new ArrayList<>();
        for (Size s : sizes) {
            labels.add(formatName(s.type) + "  " + s.width + "×" + s.height + "  " + s.fps + "fps");
        }
        new AlertDialog.Builder(this)
                .setTitle("分辨率 / 格式")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    Size sel = sizes.get(which);
                    if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) return;
                    try {
                        mCameraHelper.stopPreview();
                        mCameraHelper.setPreviewSize(sel);
                        mCameraHelper.startPreview();
                        mCameraView.setAspectRatio(sel.width, sel.height);
                        setStatus((mSelectedDeviceName == null ? "" : "") + formatName(sel.type)
                                + "  " + sel.width + "×" + sel.height + "  " + sel.fps + "fps");
                    } catch (RuntimeException e) {
                        Toast.makeText(this, "切换格式失败：" + e.getMessage(),
                                Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String formatName(int frameType) {
        if (frameType == UVCCamera.UVC_VS_FRAME_MJPEG) return "MJPEG";
        if (frameType == UVCCamera.UVC_VS_FRAME_UNCOMPRESSED) return "YUY2";
        return null;
    }

    private interface IntSetter {
        void set(int value);
    }

    private void showCameraControls() {
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) {
            Toast.makeText(this, "请先连接并打开采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        final UVCControl c = mCameraHelper.getUVCControl();
        if (c == null) {
            Toast.makeText(this, "该采集卡不支持参数调节", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        list.setPadding(pad, pad, pad, pad);

        addControl(list, "亮度", c.isBrightnessEnable(), c.getBrightnessPercent(),
                c::setBrightnessPercent);
        addControl(list, "对比度", c.isContrastEnable(), c.getContrastPercent(),
                c::setContrastPercent);
        addControl(list, "饱和度", c.isSaturationEnable(), c.getSaturationPercent(),
                c::setSaturationPercent);
        addControl(list, "锐度", c.isSharpnessEnable(), c.getSharpnessPercent(),
                c::setSharpnessPercent);
        addControl(list, "伽马", c.isGammaEnable(), c.getGammaPercent(),
                c::setGammaPercent);
        addControl(list, "增益", c.isGainEnable(), c.getGainPercent(),
                c::setGainPercent);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        new AlertDialog.Builder(this)
                .setTitle("画面调节")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void addControl(LinearLayout parent, String title, boolean enabled,
                            int value, IntSetter setter) {
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        label.setPadding(0, dp(8), 0, 0);
        parent.addView(label);

        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(Math.max(0, Math.min(100, value)));
        bar.setEnabled(enabled);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                try {
                    setter.set(seekBar.getProgress());
                } catch (RuntimeException ignored) {
                }
            }
        });
        parent.addView(bar);
    }

    private void takePicture() {
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) {
            Toast.makeText(this, "请先连接并打开采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        String name = "IMG_" + timestamp() + ".jpg";
        ImageCapture.OutputFileOptions options;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/ArongCamera");
            options = new ImageCapture.OutputFileOptions.Builder(
                    getContentResolver(),
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    values).build();
        } else {
            File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            if (dir == null) dir = new File(getFilesDir(), "pictures");
            if (!dir.exists()) dir.mkdirs();
            options = new ImageCapture.OutputFileOptions.Builder(
                    new File(dir, name)).build();
        }
        mCameraHelper.takePicture(options, new ImageCapture.OnImageCaptureCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults results) {
                Toast.makeText(MainActivity.this, "照片已保存", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(int imageCaptureError, @NonNull String message,
                                @Nullable Throwable cause) {
                Toast.makeText(MainActivity.this,
                        "拍照失败：" + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void toggleRecording() {
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) {
            Toast.makeText(this, "请先连接并打开采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        if (mCameraHelper.isRecording()) {
            mCameraHelper.stopRecording();
            mRecording = false;
            mRecordButton.setText("录像");
            return;
        }
        String name = "VID_" + timestamp() + ".mp4";
        VideoCapture.OutputFileOptions options;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/ArongCamera");
            options = new VideoCapture.OutputFileOptions.Builder(
                    getContentResolver(),
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    values).build();
        } else {
            File dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            if (dir == null) dir = new File(getFilesDir(), "movies");
            if (!dir.exists()) dir.mkdirs();
            options = new VideoCapture.OutputFileOptions.Builder(
                    new File(dir, name)).build();
        }
        mRecording = true;
        mRecordButton.setText("停止");
        mCameraHelper.startRecording(options, new VideoCapture.OnVideoCaptureCallback() {
            @Override
            public void onStart() {
            }

            @Override
            public void onVideoSaved(@NonNull VideoCapture.OutputFileResults results) {
                mRecording = false;
                mRecordButton.setText("录像");
                Toast.makeText(MainActivity.this, "录像已保存", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(int videoCaptureError, @NonNull String message,
                                @Nullable Throwable cause) {
                mRecording = false;
                mRecordButton.setText("录像");
                Toast.makeText(MainActivity.this,
                        "录像失败：" + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private final Runnable mStreamLoop = new Runnable() {
        @Override
        public void run() {
            if (!mHttpStreaming) return;
            if (mStreamClients.get() > 0 && mCameraHelper != null
                    && mCameraHelper.isCameraOpened()
                    && mStreamCaptureBusy.compareAndSet(false, true)) {
                startStreamCapture();
            }
            mStreamHandler.postDelayed(this, STREAM_INTERVAL_MS);
        }
    };

    private void toggleNetworkStream() {
        if (mHttpStreaming) {
            stopNetworkStream(true);
        } else {
            startNetworkStream();
        }
    }

    private void startNetworkStream() {
        if (mHttpStreaming) return;
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened()) {
            Toast.makeText(this, "请先连接并打开采集卡", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            mHttpServer = new ServerSocket(STREAM_PORT);
        } catch (IOException e) {
            Toast.makeText(this, "无法启动图传（端口 " + STREAM_PORT + " 被占用）",
                    Toast.LENGTH_LONG).show();
            return;
        }
        mHttpStreaming = true;
        if (mNetworkButton != null) mNetworkButton.setText("关图传");
        mStreamHandler.post(mStreamLoop);
        mHttpThread = new Thread(this::httpAcceptLoop, "ArongCameraHttp");
        mHttpThread.start();

        String ip = localIpv4();
        String message;
        if (ip == null) {
            message = "已启动 8080 端口图传服务，但没有检测到 Wi-Fi IP。请先连接 Wi-Fi。";
        } else {
            message = "同一网络下的浏览器打开：\n\nhttp://" + ip + ":" + STREAM_PORT
                    + "/\n\nMJPEG 流：\nhttp://" + ip + ":" + STREAM_PORT
                    + "/stream\n\n点击顶部“关图传”可停止。";
        }
        new AlertDialog.Builder(this)
                .setTitle("无线图传已开启")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void stopNetworkStream(boolean showToast) {
        if (!mHttpStreaming && mHttpServer == null) return;
        mHttpStreaming = false;
        mStreamHandler.removeCallbacks(mStreamLoop);
        try {
            if (mHttpServer != null) mHttpServer.close();
        } catch (IOException ignored) {
        }
        mHttpServer = null;
        mHttpThread = null;
        mStreamClients.set(0);
        mStreamCaptureBusy.set(false);
        if (mNetworkButton != null) mNetworkButton.setText("图传");
        if (showToast) {
            Toast.makeText(this, "无线图传已停止", Toast.LENGTH_SHORT).show();
        }
    }

    private void httpAcceptLoop() {
        while (mHttpStreaming) {
            try {
                final Socket socket = mHttpServer.accept();
                new Thread(() -> handleHttpClient(socket), "ArongCameraHttpClient").start();
            } catch (IOException e) {
                break;
            } catch (NullPointerException e) {
                break;
            }
        }
    }

    private void handleHttpClient(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.US_ASCII));
            String request = reader.readLine();
            if (request == null) return;
            while (true) {
                String header = reader.readLine();
                if (header == null || header.isEmpty()) break;
            }
            String path = "/";
            String[] parts = request.split(" ");
            if (parts.length > 1) path = parts[1];
            int query = path.indexOf('?');
            if (query >= 0) path = path.substring(0, query);

            OutputStream out = socket.getOutputStream();
            if ("/stream".equals(path) || "/mjpg".equals(path)) {
                streamToClient(out);
            } else {
                byte[] page = STREAM_PAGE.getBytes(StandardCharsets.UTF_8);
                String headers = "HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/html; charset=utf-8\r\n"
                        + "Content-Length: " + page.length + "\r\n"
                        + "Connection: close\r\n"
                        + "Cache-Control: no-cache\r\n\r\n";
                out.write(headers.getBytes(StandardCharsets.US_ASCII));
                out.write(page);
                out.flush();
            }
        } catch (IOException ignored) {
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void streamToClient(OutputStream out) {
        if (!mHttpStreaming) return;
        mStreamClients.incrementAndGet();
        try {
            String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n"
                    + "Cache-Control: no-cache\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(headers.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            long lastVersion = -1L;
            while (mHttpStreaming) {
                long v = mStreamVersion.get();
                if (v != lastVersion) {
                    byte[] jpeg = mStreamJpeg.get();
                    if (jpeg != null && jpeg.length > 0) {
                        String part = "--frame\r\n"
                                + "Content-Type: image/jpeg\r\n"
                                + "Content-Length: " + jpeg.length + "\r\n\r\n";
                        out.write(part.getBytes(StandardCharsets.US_ASCII));
                        out.write(jpeg);
                        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        lastVersion = v;
                    }
                }
                Thread.sleep(50L);
            }
        } catch (IOException | InterruptedException ignored) {
        } finally {
            mStreamClients.decrementAndGet();
        }
    }

    private void startStreamCapture() {
        final ICameraHelper helper = mCameraHelper;
        if (helper == null || !helper.isCameraOpened()) {
            mStreamCaptureBusy.set(false);
            return;
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageCapture.OutputFileOptions options =
                    new ImageCapture.OutputFileOptions.Builder(out).build();
            helper.takePicture(options, new ImageCapture.OnImageCaptureCallback() {
                @Override
                public void onImageSaved(@NonNull ImageCapture.OutputFileResults results) {
                    byte[] jpeg = out.toByteArray();
                    if (jpeg.length > 0) {
                        mStreamJpeg.set(jpeg);
                        mStreamVersion.incrementAndGet();
                    }
                    mStreamCaptureBusy.set(false);
                }

                @Override
                public void onError(int error, @NonNull String message,
                                    @Nullable Throwable cause) {
                    mStreamCaptureBusy.set(false);
                }
            });
        } catch (RuntimeException e) {
            mStreamCaptureBusy.set(false);
        }
    }

    private String localIpv4() {
        try {
            List<NetworkInterface> interfaces = Collections.list(
                    NetworkInterface.getNetworkInterfaces());
            String fallback = null;
            for (NetworkInterface ni : interfaces) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                for (InetAddress address : Collections.list(ni.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress()) continue;
                    String ip = address.getHostAddress();
                    if (name.startsWith("wlan") || name.startsWith("wifi")) return ip;
                    if (fallback == null) fallback = ip;
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    private static final String STREAM_PAGE =
            "<!doctype html><html><head><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<title>阿瑢相机</title>"
                    + "<style>html,body{margin:0;background:#111;color:#eee;"
                    + "font-family:sans-serif}header{padding:12px 16px;font-size:18px}"
                    + "img{display:block;width:100%;height:auto;background:#000}</style>"
                    + "</head><body><header>阿瑢相机 · 无线图传</header>"
                    + "<img src='/stream' alt='UVC stream'>"
                    + "<p style='padding:8px 16px;color:#999'>MJPEG stream: /stream</p>"
                    + "</body></html>";

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    private void applyImmersive() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }
}
