package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.ChildDevice
import com.example.data.model.DeviceCheckIn
import com.example.service.DeviceTelemetryHelper
import com.example.service.KidGuardMonitoringService
import com.example.viewmodel.KidGuardViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.math.log10
import kotlin.math.sqrt

@SuppressLint("MissingPermission")
@Composable
fun DeviceCheckInScreen(
  viewModel: KidGuardViewModel,
  activeChild: ChildDevice?,
  checkIns: List<DeviceCheckIn>,
  liveMicDb: Double,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val scope = rememberCoroutineScope()

  var showCameraPreview by remember { mutableStateOf(false) }
  var useFrontCamera by remember { mutableStateOf(false) }
  var isDualCapturing by remember { mutableStateOf(false) }
  var isCapturingScreen by remember { mutableStateOf(false) }
  var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
  var cameraProviderRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
  var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

  var isMicActive by remember { mutableStateOf(false) }
  var isPlayingAudio by remember { mutableStateOf(false) }
  var activeMediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
  val micClipFile = remember(context) { File(context.filesDir, "last_mic_checkin.wav") }
  var hasMicClip by remember { mutableStateOf(micClipFile.exists()) }

  DisposableEffect(Unit) {
    onDispose {
      activeMediaPlayer?.release()
      activeMediaPlayer = null
      cameraProviderRef?.unbindAll()
    }
  }

  val cameraPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        showCameraPreview = true
      } else {
        viewModel.showMessage("Camera permission denied.")
      }
    }

  val micPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        isMicActive = true
      } else {
        viewModel.showMessage("Microphone permission denied.")
      }
    }

  val screenProjectionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK && result.data != null) {
        isCapturingScreen = true
        scope.launch {
          try {
            KidGuardMonitoringService.ensureMediaProjectionForeground(context)
            val mpm =
              context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection =
              try {
                mpm.getMediaProjection(result.resultCode, result.data!!)
              } catch (_: Exception) {
                null
              }
            if (projection == null) {
              viewModel.showMessage("Could not start screen projection.")
              return@launch
            }
            val fgApp = DeviceTelemetryHelper.getCurrentForegroundPackage(context) ?: "KidGuard"
            val captured = captureSingleScreenFrame(context, projection)
            try {
              projection.stop()
            } catch (_: Exception) {}
            if (captured != null) {
              viewModel.submitBitmapCheckIn(
                channel = "SCREEN",
                bitmap = captured,
                summary = "Screen safety snapshot • Foreground: $fgApp",
                foregroundApp = fgApp,
              )
            } else {
              viewModel.showMessage("Screen snapshot timed out. Please try again.")
            }
          } finally {
            KidGuardMonitoringService.releaseMediaProjectionForeground(context)
            isCapturingScreen = false
          }
        }
      } else {
        viewModel.showMessage("Screen capture permission was cancelled.")
      }
    }

  // Re-bind CameraX cleanly whenever preview visibility or front/back selector changes
  LaunchedEffect(showCameraPreview, useFrontCamera, previewViewRef) {
    if (!showCameraPreview) return@LaunchedEffect
    val pv = previewViewRef ?: return@LaunchedEffect

    val provider =
      cameraProviderRef
        ?: suspendCancellableCoroutine<ProcessCameraProvider> { cont ->
          val future = ProcessCameraProvider.getInstance(context)
          future.addListener(
            {
              try {
                if (cont.isActive) cont.resume(future.get())
              } catch (_: Exception) {}
            },
            ContextCompat.getMainExecutor(context),
          )
        }.also { cameraProviderRef = it }

    val preferredSelector =
      if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
      else CameraSelector.DEFAULT_BACK_CAMERA

    val hasPreferred =
      try {
        provider.hasCamera(preferredSelector)
      } catch (_: Exception) {
        false
      }

    if (!hasPreferred) {
      val fallbackSelector =
        if (useFrontCamera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
      val hasFallback =
        try {
          provider.hasCamera(fallbackSelector)
        } catch (_: Exception) {
          false
        }
      if (hasFallback) {
        viewModel.showMessage(
          "${if (useFrontCamera) "Front" else "Back"} camera not found on this device. Switching lens."
        )
        useFrontCamera = !useFrontCamera
      } else {
        viewModel.showMessage("No camera hardware available on this device.")
        showCameraPreview = false
      }
      return@LaunchedEffect
    }

    val preview = Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
    val capture =
      ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .build()
    imageCapture = null
    try {
      provider.unbindAll()
      provider.bindToLifecycle(lifecycleOwner, preferredSelector, preview, capture)
      imageCapture = capture
    } catch (_: Exception) {
      viewModel.showMessage("Failed to start camera preview.")
    }
  }

  DisposableEffect(showCameraPreview) {
    onDispose {
      if (!showCameraPreview) {
        cameraProviderRef?.unbindAll()
        previewViewRef = null
        imageCapture = null
      }
    }
  }

  // Real AudioRecord PCM decibel sampler + WAV recorder while mic check-in is active
  DisposableEffect(isMicActive) {
    if (!isMicActive) {
      onDispose {}
    } else {
      val job =
        scope.launch(Dispatchers.IO) {
          var selectedRate = 16000
          var recorder: AudioRecord? = null
          for (rate in listOf(16000, 44100, 8000)) {
            val minBuf =
              AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
              )
            if (minBuf <= 0) continue
            val candidate =
              try {
                AudioRecord(
                  MediaRecorder.AudioSource.MIC,
                  rate,
                  AudioFormat.CHANNEL_IN_MONO,
                  AudioFormat.ENCODING_PCM_16BIT,
                  minBuf * 2,
                )
              } catch (_: Exception) {
                null
              }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
              recorder = candidate
              selectedRate = rate
              break
            } else {
              candidate?.release()
            }
          }

          if (recorder == null) {
            withContext(NonCancellable + Dispatchers.Main) {
              isMicActive = false
              viewModel.showMessage("Microphone hardware unavailable or busy on this device.")
            }
            return@launch
          }

          val readBufSize =
            AudioRecord.getMinBufferSize(
              selectedRate,
              AudioFormat.CHANNEL_IN_MONO,
              AudioFormat.ENCODING_PCM_16BIT,
            )
              .coerceAtLeast(1024)
          val samples = ShortArray(readBufSize / 2)
          val pcmBytes = ByteArrayOutputStream()
          var dbSum = 0.0
          var ticks = 0
          val startTime = System.currentTimeMillis()
          var recordedAny = false

          try {
            recorder.startRecording()
            while (isActive) {
              val read = recorder.read(samples, 0, samples.size)
              if (read > 0) {
                recordedAny = true
                var sumSq = 0.0
                for (i in 0 until read) {
                  val s = samples[i]
                  sumSq += s.toDouble() * s.toDouble()
                  pcmBytes.write(s.toInt() and 0xFF)
                  pcmBytes.write((s.toInt() shr 8) and 0xFF)
                }
                val rms = sqrt(sumSq / read).coerceAtLeast(1.0)
                val db = (20.0 * log10(rms)).coerceIn(0.0, 120.0)
                dbSum += db
                ticks++
                withContext(Dispatchers.Main) { viewModel.updateLiveMicDb(db) }
              }
              delay(150)
            }
          } catch (_: Exception) {
            withContext(NonCancellable + Dispatchers.Main) {
              isMicActive = false
              viewModel.showMessage("Microphone recording failed.")
            }
          } finally {
            try {
              if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
              }
            } catch (_: Exception) {}
            try {
              recorder.release()
            } catch (_: Exception) {}

            val rawPcm = pcmBytes.toByteArray()
            if (rawPcm.isNotEmpty()) {
              writeWavFile(micClipFile, rawPcm, selectedRate)
            }
            val durationSec =
              ((System.currentTimeMillis() - startTime) / 1000L).toInt().coerceAtLeast(1)
            val avgDb = if (ticks > 0) dbSum / ticks else 0.0
            withContext(NonCancellable + Dispatchers.Main) {
              hasMicClip = micClipFile.exists() && micClipFile.length() > 44L
              if (recordedAny) {
                viewModel.submitMicCheckIn(avgDb = avgDb, durationSec = durationSec)
              }
              viewModel.updateLiveMicDb(0.0)
            }
          }
        }
      onDispose { job.cancel() }
    }
  }

  if (activeChild == null) {
    BoxEmptyNotice("Select or add a child profile in Location/Overview to manage Camera, Mic, and Screen check-ins.")
    return
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    // Transparency Notice
    item {
      Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(Icons.Rounded.VerifiedUser, contentDescription = null)
          Column {
            Text("Consent-Based Safety Check-Ins", style = MaterialTheme.typography.labelLarge)
            Text(
              "Front & Back Camera, Mic & Screen access always show an active indicator and require OS permission consent.",
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }
    }

    // Parent Check-In Request Controls
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text("Request Safety Check-In from ${activeChild.name}", style = MaterialTheme.typography.titleMedium)
          Text(
            text = "Pending request: ${activeChild.activeCheckInRequest.uppercase()}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { viewModel.updateContentFilter(activeCheckInRequest = "camera") },
              modifier = Modifier.weight(1f),
            ) {
              Text("Camera")
            }
            OutlinedButton(
              onClick = { viewModel.updateContentFilter(activeCheckInRequest = "mic") },
              modifier = Modifier.weight(1f),
            ) {
              Text("Mic")
            }
            OutlinedButton(
              onClick = { viewModel.updateContentFilter(activeCheckInRequest = "screen") },
              modifier = Modifier.weight(1f),
            ) {
              Text("Screen")
            }
          }
        }
      }
    }

    // Hardware Channel 1: Dual Camera Check-In (Front + Back CameraX)
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text("Dual Camera Check-In", style = MaterialTheme.typography.titleMedium)
            }
            if (showCameraPreview) {
              OutlinedButton(
                onClick = { useFrontCamera = !useFrontCamera },
                enabled = !isDualCapturing,
                modifier = Modifier.testTag("switch_camera_lens_button"),
              ) {
                Icon(Icons.Rounded.Cameraswitch, contentDescription = "Switch camera", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (useFrontCamera) "Front" else "Back")
              }
            }
          }

          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = !useFrontCamera,
              onClick = { useFrontCamera = false },
              enabled = !isDualCapturing,
              shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
              Text("Back Camera")
            }
            SegmentedButton(
              selected = useFrontCamera,
              onClick = { useFrontCamera = true },
              enabled = !isDualCapturing,
              shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
              Text("Front Camera")
            }
          }

          if (showCameraPreview) {
            AndroidView(
              factory = { ctx ->
                PreviewView(ctx).also { previewViewRef = it }
              },
              modifier =
                Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(14.dp)),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Button(
                onClick = {
                  val cap = imageCapture ?: run {
                    viewModel.showMessage("Camera is still initializing, wait a moment.")
                    return@Button
                  }
                  val lensLabel = if (useFrontCamera) "Front" else "Back"
                  cap.takePicture(
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageCapturedCallback() {
                      override fun onCaptureSuccess(image: ImageProxy) {
                        val bmp = imageProxyToBitmap(image, mirrorHorizontally = useFrontCamera)
                        image.close()
                        if (bmp != null) {
                          viewModel.submitBitmapCheckIn(
                            channel = "CAMERA",
                            bitmap = bmp,
                            summary = "Camera safety snapshot ($lensLabel Camera)",
                          )
                        } else {
                          viewModel.showMessage("Could not decode camera photo.")
                        }
                        showCameraPreview = false
                      }

                      override fun onError(exception: ImageCaptureException) {
                        viewModel.showMessage(
                          exception.message ?: "Camera capture failed. Please retry."
                        )
                        showCameraPreview = false
                      }
                    },
                  )
                },
                enabled = !isDualCapturing,
                modifier = Modifier.weight(1f),
              ) {
                Text("Capture ${if (useFrontCamera) "Front" else "Back"}")
              }

              OutlinedButton(
                onClick = {
                  if (isDualCapturing) return@OutlinedButton
                  isDualCapturing = true
                  scope.launch {
                    try {
                      val firstCapture = imageCapture
                      val firstIsFront = useFrontCamera
                      val firstLabel = if (firstIsFront) "Front" else "Back"
                      val firstBmp = firstCapture?.let { takePhotoAsync(context, it, firstIsFront) }
                      if (firstBmp != null) {
                        viewModel.submitBitmapCheckIn(
                          channel = "CAMERA",
                          bitmap = firstBmp,
                          summary = "Dual Camera Check-In ($firstLabel Camera)",
                        )
                      }
                      // Check if second lens exists on device before switching
                      val secondIsFront = !firstIsFront
                      val secondSelector =
                        if (secondIsFront) CameraSelector.DEFAULT_FRONT_CAMERA
                        else CameraSelector.DEFAULT_BACK_CAMERA
                      val hasSecondLens =
                        try {
                          cameraProviderRef?.hasCamera(secondSelector) == true
                        } catch (_: Exception) {
                          false
                        }
                      if (hasSecondLens) {
                        useFrontCamera = secondIsFront
                        var waitedMs = 0L
                        while (waitedMs < 2500L && (imageCapture == null || imageCapture === firstCapture)) {
                          delay(100)
                          waitedMs += 100
                        }
                        delay(350)
                        val secondLabel = if (secondIsFront) "Front" else "Back"
                        val secondBmp = imageCapture?.let { takePhotoAsync(context, it, secondIsFront) }
                        if (secondBmp != null) {
                          viewModel.submitBitmapCheckIn(
                            channel = "CAMERA",
                            bitmap = secondBmp,
                            summary = "Dual Camera Check-In ($secondLabel Camera)",
                          )
                        }
                      } else {
                        viewModel.showMessage("Only one camera lens detected; captured $firstLabel camera.")
                      }
                    } finally {
                      isDualCapturing = false
                      showCameraPreview = false
                    }
                  }
                },
                enabled = !isDualCapturing,
                modifier = Modifier.weight(1f).testTag("capture_both_cameras_button"),
              ) {
                Text(if (isDualCapturing) "Capturing..." else "Capture Both")
              }
            }
            OutlinedButton(
              onClick = { showCameraPreview = false },
              enabled = !isDualCapturing,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Close Camera")
            }
          } else {
            Button(
              onClick = {
                if (DeviceTelemetryHelper.hasPermission(context, Manifest.permission.CAMERA)) {
                  showCameraPreview = true
                } else {
                  cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("camera_checkin_button"),
            ) {
              Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Open Front & Back Camera Check-In")
            }
          }
        }
      }
    }

    // Hardware Channel 2: Mic Ambient Audio Check-In + Playable Clip
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
              Text("Microphone Check-In (Live dB + Clip)", style = MaterialTheme.typography.titleMedium)
            }
            Text(
              text = "${"%.1f".format(liveMicDb)} dB",
              style = MaterialTheme.typography.labelLarge,
            )
          }

          val meterColor =
            if (isMicActive) MaterialTheme.colorScheme.secondary
            else MaterialTheme.colorScheme.surfaceVariant
          val trackColor = MaterialTheme.colorScheme.surfaceVariant
          Canvas(modifier = Modifier.fillMaxWidth().height(16.dp)) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(16f, 16f))
            val fraction = (liveMicDb / 100.0).toFloat().coerceIn(0.03f, 1f)
            drawRoundRect(
              color = meterColor,
              size = Size(size.width * fraction, size.height),
              cornerRadius = CornerRadius(16f, 16f),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = {
                if (isMicActive) {
                  isMicActive = false
                } else if (
                  DeviceTelemetryHelper.hasPermission(context, Manifest.permission.RECORD_AUDIO)
                ) {
                  isMicActive = true
                } else {
                  micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
              },
              modifier = Modifier.weight(1f).testTag("mic_checkin_button"),
            ) {
              Icon(
                imageVector = if (isMicActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(if (isMicActive) "Stop & Sync" else "Record Mic")
            }

            if (hasMicClip && !isMicActive) {
              OutlinedButton(
                onClick = {
                  if (isPlayingAudio) {
                    activeMediaPlayer?.release()
                    activeMediaPlayer = null
                    isPlayingAudio = false
                  } else if (micClipFile.exists()) {
                    isPlayingAudio = true
                    try {
                      activeMediaPlayer?.release()
                      val player =
                        MediaPlayer().apply {
                          setDataSource(micClipFile.absolutePath)
                          setOnCompletionListener { mp ->
                            mp.release()
                            activeMediaPlayer = null
                            isPlayingAudio = false
                          }
                          setOnErrorListener { mp, _, _ ->
                            mp.release()
                            activeMediaPlayer = null
                            isPlayingAudio = false
                            true
                          }
                          prepare()
                          start()
                        }
                      activeMediaPlayer = player
                    } catch (_: Exception) {
                      activeMediaPlayer?.release()
                      activeMediaPlayer = null
                      isPlayingAudio = false
                      viewModel.showMessage("Could not play audio clip.")
                    }
                  }
                },
              ) {
                Icon(
                  imageVector = if (isPlayingAudio) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                  contentDescription = if (isPlayingAudio) "Stop clip" else "Play mic clip",
                  modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(if (isPlayingAudio) "Stop" else "Play Clip")
              }
            }
          }
        }
      }
    }

    // Hardware Channel 3: Screen Capture Check-In (MediaProjection)
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Rounded.ScreenShare, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text("Screen Check-In (MediaProjection)", style = MaterialTheme.typography.titleMedium)
          }
          Text(
            text =
              "Captures an authorized screen snapshot and current foreground app status after OS consent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Button(
            onClick = {
              if (isCapturingScreen) return@Button
              val mpm =
                context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
              screenProjectionLauncher.launch(mpm.createScreenCaptureIntent())
            },
            enabled = !isCapturingScreen,
            modifier = Modifier.fillMaxWidth().testTag("screen_checkin_button"),
          ) {
            Icon(Icons.Rounded.ScreenShare, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (isCapturingScreen) "Capturing Screen..." else "Capture Screen Check-In")
          }
        }
      }
    }

    // Synced Check-In Feed
    item {
      Text("Synced Check-In History (${checkIns.size})", style = MaterialTheme.typography.titleMedium)
    }

    items(checkIns, key = { it.id }) { item ->
      val decodedBitmap =
        remember(item.previewBase64) {
          item.previewBase64?.let { b64 ->
            try {
              val bytes = Base64.decode(b64, Base64.DEFAULT)
              BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) {
              null
            }
          }
        }

      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = MaterialTheme.colorScheme.primaryContainer,
            ) {
              Text(
                text = "${item.channel} • ${item.status}",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
            Text(
              text = formatShortTime(item.capturedAtMillis),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          Text(text = item.summary, style = MaterialTheme.typography.bodyMedium)

          if (decodedBitmap != null) {
            Image(
              bitmap = decodedBitmap.asImageBitmap(),
              contentDescription = "${item.channel} check-in snapshot",
              modifier =
                Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)),
              contentScale = ContentScale.Crop,
            )
          }
        }
      }
    }
  }
}

private suspend fun takePhotoAsync(
  context: Context,
  imageCapture: ImageCapture,
  mirrorHorizontally: Boolean,
): Bitmap? =
  suspendCancellableCoroutine { cont ->
    imageCapture.takePicture(
      ContextCompat.getMainExecutor(context),
      object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
          val bmp = imageProxyToBitmap(image, mirrorHorizontally = mirrorHorizontally)
          image.close()
          if (cont.isActive) cont.resume(bmp)
        }

        override fun onError(exception: ImageCaptureException) {
          if (cont.isActive) cont.resume(null)
        }
      },
    )
  }

private fun imageProxyToBitmap(image: ImageProxy, mirrorHorizontally: Boolean = false): Bitmap? {
  val buffer = image.planes[0].buffer
  val bytes = ByteArray(buffer.remaining())
  buffer.get(bytes)
  val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
  val rotation = image.imageInfo.rotationDegrees
  if (rotation == 0 && !mirrorHorizontally) return raw
  val matrix = Matrix()
  if (rotation != 0) matrix.postRotate(rotation.toFloat())
  if (mirrorHorizontally) matrix.postScale(-1f, 1f)
  return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
}

private fun writeWavFile(file: File, pcmData: ByteArray, sampleRate: Int) {
  val totalDataLen = pcmData.size + 36
  val byteRate = sampleRate * 2 // 16-bit mono
  val header =
    byteArrayOf(
      'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
      (totalDataLen and 0xff).toByte(),
      ((totalDataLen shr 8) and 0xff).toByte(),
      ((totalDataLen shr 16) and 0xff).toByte(),
      ((totalDataLen shr 24) and 0xff).toByte(),
      'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(),
      'f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte(),
      16, 0, 0, 0,
      1, 0,
      1, 0,
      (sampleRate and 0xff).toByte(),
      ((sampleRate shr 8) and 0xff).toByte(),
      ((sampleRate shr 16) and 0xff).toByte(),
      ((sampleRate shr 24) and 0xff).toByte(),
      (byteRate and 0xff).toByte(),
      ((byteRate shr 8) and 0xff).toByte(),
      ((byteRate shr 16) and 0xff).toByte(),
      ((byteRate shr 24) and 0xff).toByte(),
      2, 0,
      16, 0,
      'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte(),
      (pcmData.size and 0xff).toByte(),
      ((pcmData.size shr 8) and 0xff).toByte(),
      ((pcmData.size shr 16) and 0xff).toByte(),
      ((pcmData.size shr 24) and 0xff).toByte(),
    )
  FileOutputStream(file).use { out ->
    out.write(header)
    out.write(pcmData)
  }
}

private suspend fun captureSingleScreenFrame(
  context: Context,
  projection: MediaProjection?,
): Bitmap? =
  withContext(Dispatchers.Default) {
    if (projection == null) return@withContext null
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val (rawWidth, rawHeight, density) =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = wm.currentWindowMetrics.bounds
        Triple(bounds.width(), bounds.height(), context.resources.displayMetrics.densityDpi)
      } else {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
      }
    val width = (rawWidth / 2).coerceAtLeast(360)
    val height = (rawHeight / 2).coerceAtLeast(640)

    val handlerThread = HandlerThread("KidGuardScreenCap").apply { start() }
    val bgHandler = Handler(handlerThread.looper)
    val mainHandler = Handler(Looper.getMainLooper())
    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    val frameReady = CompletableDeferred<Bitmap?>()
    var virtualDisplay: VirtualDisplay? = null

    val projectionCallback =
      object : MediaProjection.Callback() {
        override fun onStop() {
          if (!frameReady.isCompleted) frameReady.complete(null)
        }
      }

    try {
      // Required on Android 14+ (API 34+) BEFORE calling createVirtualDisplay
      projection.registerCallback(projectionCallback, mainHandler)

      reader.setOnImageAvailableListener(
        { ir ->
          if (frameReady.isCompleted) return@setOnImageAvailableListener
          val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
          try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val bmp =
              Bitmap.createBitmap(
                width + rowPadding / pixelStride,
                height,
                Bitmap.Config.ARGB_8888,
              )
            bmp.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
            frameReady.complete(cropped)
          } catch (_: Exception) {
            frameReady.complete(null)
          } finally {
            image.close()
          }
        },
        bgHandler,
      )

      virtualDisplay =
        projection.createVirtualDisplay(
          "KidGuardCheckIn",
          width,
          height,
          density,
          DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
          reader.surface,
          null,
          bgHandler,
        )

      withTimeoutOrNull(2500L) { frameReady.await() }
    } catch (_: Exception) {
      null
    } finally {
      try {
        projection.unregisterCallback(projectionCallback)
      } catch (_: Exception) {}
      try {
        virtualDisplay?.release()
      } catch (_: Exception) {}
      try {
        reader.close()
      } catch (_: Exception) {}
      handlerThread.quitSafely()
    }
  }
