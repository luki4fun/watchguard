package me.watchguard.app.alarm

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Silently captures a photo from the front camera when the alarm triggers.
 * Saves to internal storage (not accessible without root/Device Owner).
 */
class ThiefCameraCapture(private val context: Context) {

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    fun capture() {
        try {
            startBackgroundThread()
            openFrontCamera()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start camera capture", e)
            cleanup()
        }
    }

    fun stop() {
        cleanup()
    }

    private fun openFrontCamera() {
        val cameraManager = context.getSystemService(CameraManager::class.java)
        val frontCameraId = cameraManager.cameraIdList.firstOrNull { id ->
            val facing = cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING)
            facing == CameraCharacteristics.LENS_FACING_FRONT
        }

        if (frontCameraId == null) {
            Log.w(TAG, "No front camera found")
            cleanup()
            return
        }

        // Get the largest JPEG size
        val characteristics = cameraManager.getCameraCharacteristics(frontCameraId)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)
        val size = jpegSizes?.maxByOrNull { it.width * it.height }
            ?: run {
                Log.w(TAG, "No JPEG output sizes available")
                cleanup()
                return
            }

        imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    saveImage(bytes)
                } finally {
                    image.close()
                    // One shot — clean up after capture
                    backgroundHandler?.post { cleanup() }
                }
            }, backgroundHandler)
        }

        cameraManager.openCamera(frontCameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                cameraDevice = camera
                createCaptureSession()
            }

            override fun onDisconnected(camera: CameraDevice) {
                Log.w(TAG, "Camera disconnected")
                cleanup()
            }

            override fun onError(camera: CameraDevice, error: Int) {
                Log.e(TAG, "Camera error: $error")
                cleanup()
            }
        }, backgroundHandler)
    }

    private fun createCaptureSession() {
        val camera = cameraDevice ?: return
        val reader = imageReader ?: return

        @Suppress("DEPRECATION")
        camera.createCaptureSession(
            listOf(reader.surface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    takePicture(session)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    Log.e(TAG, "Capture session configuration failed")
                    cleanup()
                }
            },
            backgroundHandler
        )
    }

    private fun takePicture(session: CameraCaptureSession) {
        val camera = cameraDevice ?: return
        val reader = imageReader ?: return

        val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(reader.surface)
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }

        session.capture(captureBuilder.build(), object : CameraCaptureSession.CaptureCallback() {
            // Image available listener handles saving
        }, backgroundHandler)

        Log.i(TAG, "Capture request sent")
    }

    private fun saveImage(bytes: ByteArray) {
        val captureDir = File(context.filesDir, "captures")
        captureDir.mkdirs()

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(captureDir, "thief_$timestamp.jpg")

        file.writeBytes(bytes)
        Log.i(TAG, "Thief photo saved: ${file.absolutePath} (${bytes.size / 1024}KB)")
    }

    private fun cleanup() {
        try {
            captureSession?.close()
        } catch (_: Exception) {}
        captureSession = null

        try {
            cameraDevice?.close()
        } catch (_: Exception) {}
        cameraDevice = null

        try {
            imageReader?.close()
        } catch (_: Exception) {}
        imageReader = null

        stopBackgroundThread()
    }

    private fun startBackgroundThread() {
        backgroundThread = HandlerThread("WatchGuard:Camera").apply { start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join(3000)
        } catch (_: InterruptedException) {}
        backgroundThread = null
        backgroundHandler = null
    }

    companion object {
        private const val TAG = "WatchGuard:Camera"
    }
}
