package com.arongfly.camera;

import android.graphics.SurfaceTexture;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.view.Surface;

import androidx.annotation.NonNull;

import com.herohan.uvcapp.CameraHelper;
import com.herohan.uvcapp.ICameraHelper;
import com.pedro.encoder.input.sources.OrientationConfig;
import com.pedro.encoder.input.sources.OrientationForced;
import com.pedro.encoder.input.sources.video.VideoSource;

/**
 * RootEncoder video source backed by UVCAndroid. Unlike RootEncoder's
 * CameraUvcSource, this ignores non-UVC USB devices (the DJI controller exposes
 * C5 and other USB devices before the capture card), so the normal USB access
 * prompt is raised only for the capture card.
 */
public final class ArongUvcSource extends VideoSource {
    private ICameraHelper cameraHelper;
    private Surface surface;
    private boolean running;
    private String selectedDeviceName;

    @Override
    protected boolean create(int width, int height, int fps, int rotation) {
        return true;
    }

    @Override
    public void start(SurfaceTexture surfaceTexture) {
        setSurfaceTexture(surfaceTexture);
        if (isRunning()) return;
        surface = new Surface(surfaceTexture);
        cameraHelper = new CameraHelper();
        cameraHelper.setStateCallback(stateCallback);
        running = true;
    }

    @Override
    public void stop() {
        if (surface != null) {
            try {
                if (cameraHelper != null) cameraHelper.removeSurface(surface);
            } catch (RuntimeException ignored) {
            }
            surface.release();
            surface = null;
        }
        if (cameraHelper != null) {
            try {
                cameraHelper.release();
            } catch (RuntimeException ignored) {
            }
            cameraHelper = null;
        }
        selectedDeviceName = null;
        running = false;
    }

    @Override
    public void release() {
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public OrientationConfig getOrientationConfig() {
        return new OrientationConfig(null, null, OrientationForced.LANDSCAPE);
    }

    private static boolean isUvcDevice(UsbDevice device) {
        if (device == null) return false;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            if (device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) {
                return true;
            }
        }
        return false;
    }

    private final ICameraHelper.StateCallback stateCallback = new ICameraHelper.StateCallback() {
        @Override
        public void onAttach(UsbDevice device) {
            if (!isUvcDevice(device) || cameraHelper == null) return;
            if (selectedDeviceName == null) {
                selectedDeviceName = device.getDeviceName();
                cameraHelper.selectDevice(device);
            }
        }

        @Override
        public void onDeviceOpen(UsbDevice device, boolean isFirstOpen) {
            if (cameraHelper != null && isUvcDevice(device)) {
                cameraHelper.openCamera();
            }
        }

        @Override
        public void onCameraOpen(UsbDevice device) {
            if (cameraHelper == null) return;
            cameraHelper.startPreview();
            if (surface != null && surface.isValid()) {
                cameraHelper.addSurface(surface, false);
            }
        }

        @Override
        public void onCameraClose(UsbDevice device) {
        }

        @Override
        public void onDeviceClose(UsbDevice device) {
        }

        @Override
        public void onDetach(UsbDevice device) {
            if (selectedDeviceName != null
                    && selectedDeviceName.equals(device.getDeviceName())) {
                selectedDeviceName = null;
            }
        }

        @Override
        public void onCancel(UsbDevice device) {
        }
    };
}
