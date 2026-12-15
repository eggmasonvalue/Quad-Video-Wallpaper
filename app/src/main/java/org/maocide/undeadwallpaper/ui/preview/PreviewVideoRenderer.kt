package org.maocide.undeadwallpaper.ui.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.opengl.Matrix
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.RenderTransforms
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.render.AmbientBackdropLayer
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
import org.maocide.undeadwallpaper.render.RenderShaders
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.FileLogger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGL11
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface

/**
 * Dedicated OpenGL ES 2.0 video renderer for the Compose UI preview TextureView.
 *
 * Mirrors the exact fragment shader grading (contrast, saturation, brightness) and orthographic
 * MVP matrix math of [org.maocide.undeadwallpaper.service.GLVideoRenderer] while remaining
 * completely decoupled from WallpaperService lifecycle, parallax launcher offsets, and
 * canvas fallback mechanisms.
 */
class PreviewVideoRenderer(context: Context) {

    private val tag: String = javaClass.simpleName

    private var eglDisplay: EGLDisplay? = EGL10.EGL_NO_DISPLAY
    private var eglContext: EGLContext? = EGL10.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface? = EGL10.EGL_NO_SURFACE
    private var egl: EGL10? = null

    private var inputSurfaceTexture: SurfaceTexture? = null

    @Volatile
    private var videoSurface: Surface? = null
    private var videoSurfaceDeferred = CompletableDeferred<Surface?>()
    private var textureId: Int = 0

    // Clean rendering: no package/signature calibration. Full luma, zero offset.
    private val hardwareCalibrationOffset: Float = 0f
    private val effectiveLumaScale: Float = 1.0f

    @Volatile
    private var videoWidth = 0

    @Volatile
    private var videoHeight = 0

    @Volatile
    private var viewportWidth = 0

    @Volatile
    private var viewportHeight = 0

    @Volatile
    private var viewportChanged = false

    @Volatile
    private var isPendingMatrixUpdate = false

    @Volatile
    private var isReleased = false

    private val surfaceAttached = AtomicBoolean(false)
    private val hasPendingFrame = AtomicBoolean(false)
    private var hasDecodedFrame = false

    // Tier 2 Ambient Blurred Video Backdrop layer (GL_TEXTURE2)
    private val ambientBackdrop = AmbientBackdropLayer()
    private var isViewportOccluded = false

    fun setAmbientBackdrop(bitmap: Bitmap?) {
        ambientBackdrop.setBitmap(bitmap)
    }

    private val mvpMatrix = FloatArray(16)
    private val stMatrix = FloatArray(16)
    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)

    private val glExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PreviewGLThread")
    }
    private val glDispatcher = glExecutor.asCoroutineDispatcher()
    private val renderScope = CoroutineScope(glDispatcher + Job())

    private val renderSignal = Channel<Unit>(Channel.CONFLATED)

    private var programId = 0
    private var maPositionHandle = 0
    private var maTextureHandle = 0
    private var muMVPMatrixHandle = 0
    private var muSTMatrixHandle = 0
    private var muBrightnessHandle = 0
    private var muContrastHandle = 0
    private var muSaturationHandle = 0

    private val triangleVerticesData = floatArrayOf(
        -1.0f, -1.0f, 0f, 0f, 0f,
        1.0f, -1.0f, 0f, 1f, 0f,
        -1.0f, 1.0f, 0f, 0f, 1f,
        1.0f, 1.0f, 0f, 1f, 1f
    )
    private val triangleVertices: FloatBuffer

    // Triple-Buffer Mailbox for thread-safe lock-free transform handoff (0 GC allocations)
    private val producerState = RenderTransforms()
    private var writeBuffer = RenderTransforms()
    private val sharedMailbox = AtomicReference(RenderTransforms())
    private var readBuffer = RenderTransforms()
    private val zeroDeltas = KineticDeltas()

    @Volatile
    private var hasNewTransforms = false

    init {
        triangleVertices = ByteBuffer.allocateDirect(triangleVerticesData.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        triangleVertices.put(triangleVerticesData).position(0)
        Matrix.setIdentityM(stMatrix, 0)
    }

    /**
     * Publishes video settings synthesized with display luma scaling into the Triple-Buffer Mailbox.
     */
    fun publishTransforms(settings: VideoSettings) {
        producerState.synthesize(
            settings = settings,
            deltas = zeroDeltas,
            effectiveLumaScale = effectiveLumaScale,
            parallaxX = 0f
        )
        writeBuffer.copyFrom(producerState)
        writeBuffer = sharedMailbox.getAndSet(writeBuffer)
        hasNewTransforms = true
    }

    private fun latchTransforms(): RenderTransforms {
        if (hasNewTransforms) {
            hasNewTransforms = false
            readBuffer = sharedMailbox.getAndSet(readBuffer)
        }
        return readBuffer
    }

    fun onSurfaceAvailable(outputSurfaceTexture: SurfaceTexture, width: Int, height: Int) {
        if (isReleased) return
        if (!surfaceAttached.compareAndSet(false, true)) {
            if (width > 0 && height > 0 && (viewportWidth != width || viewportHeight != height)) {
                outputSurfaceTexture.setDefaultBufferSize(width, height)
                onSurfaceSizeChanged(width, height)
            }
            return
        }
        if (width > 0 && height > 0) {
            outputSurfaceTexture.setDefaultBufferSize(width, height)
            viewportWidth = width
            viewportHeight = height
            viewportChanged = true
        }
        renderScope.launch {
            if (isReleased) return@launch
            try {
                initGL(outputSurfaceTexture)
                renderLoop()
            } catch (e: Exception) {
                FileLogger.e(tag, "Failed to initialize Preview GL; failing closed with null surface", e)
                releaseGL()
                if (!videoSurfaceDeferred.isCompleted) {
                    videoSurfaceDeferred.complete(null)
                }
            }
        }
    }

    fun onSurfaceSizeChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        viewportWidth = width
        viewportHeight = height
        viewportChanged = true
        renderSignal.trySend(Unit)
    }

    fun setVideoSize(width: Int, height: Int) {
        if (videoWidth != width || videoHeight != height) {
            videoWidth = width
            videoHeight = height
            isPendingMatrixUpdate = true
        }
    }

    fun requestRender() {
        if (!isReleased) {
            renderSignal.trySend(Unit)
        }
    }

    fun getVideoSurface(): Surface? {
        val s = videoSurface
        return if (s != null && s.isValid) s else null
    }

    suspend fun waitForVideoSurface(): Surface? {
        val current = getVideoSurface()
        if (current != null) return current
        return videoSurfaceDeferred.await()
    }

    /**
     * Signals the GL render loop to terminate and waits briefly for EGL surface teardown
     * so the underlying TextureView SurfaceTexture can be safely reused or destroyed.
     */
    fun release() {
        if (isReleased) return
        isReleased = true
        renderSignal.close()
        glExecutor.shutdown()
        try {
            glExecutor.awaitTermination(250L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private suspend fun renderLoop() {
        try {
            for (signal in renderSignal) {
                if (isReleased) break
                if (egl == null || eglDisplay == EGL10.EGL_NO_DISPLAY || eglContext == EGL10.EGL_NO_CONTEXT) {
                    continue
                }
                val tex = inputSurfaceTexture ?: continue

                if (hasPendingFrame.compareAndSet(true, false)) {
                    try {
                        tex.updateTexImage()
                        tex.getTransformMatrix(stMatrix)
                        hasDecodedFrame = true
                    } catch (e: Exception) {
                        FileLogger.w(tag, "Preview SurfaceTexture update failed: ${e.message}")
                        continue
                    }
                }

                if (viewportChanged) {
                    GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
                    isPendingMatrixUpdate = true
                    viewportChanged = false
                }

                if (hasNewTransforms) {
                    latchTransforms()
                    isPendingMatrixUpdate = true
                }

                if (isPendingMatrixUpdate) {
                    updateMatrix()
                    isPendingMatrixUpdate = false
                }

                if (!hasDecodedFrame) {
                    continue
                }

                try {
                    drawFrame()
                    val swapResult = egl?.eglSwapBuffers(eglDisplay, eglSurface)
                    if (swapResult == false) {
                        val error = egl?.eglGetError()
                        if (error == EGL11.EGL_CONTEXT_LOST ||
                            error == EGL11.EGL_BAD_SURFACE ||
                            error == EGL11.EGL_BAD_NATIVE_WINDOW ||
                            error == EGL11.EGL_BAD_ALLOC
                        ) {
                            FileLogger.w(tag, "Preview GL Surface/Context lost (Error: $error)")
                            break
                        }
                    }
                } catch (t: Throwable) {
                    FileLogger.e(tag, "Preview Render Error: ${t.message}")
                }
            }
        } finally {
            releaseGL()
        }
    }

    private fun drawFrame() {
        val calFactor = ColorMathHelper.computeCalibrationAttenuation(hardwareCalibrationOffset)
        GLES20.glClearColor(
            readBuffer.clearR * calFactor,
            readBuffer.clearG * calFactor,
            readBuffer.clearB * calFactor,
            1.0f
        )
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT or GLES20.GL_COLOR_BUFFER_BIT)

        if (!isViewportOccluded && readBuffer.backdropMode == BackdropMode.AMBIENT_BLUR) {
            ambientBackdrop.draw(
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                brightness = readBuffer.brightness,
                contrast = readBuffer.contrast,
                saturation = readBuffer.saturation,
                hardwareCalibrationOffset = hardwareCalibrationOffset,
                baseProgramId = programId
            )
        }

        GLES20.glUseProgram(programId)

        triangleVertices.position(0)
        GLES20.glVertexAttribPointer(maPositionHandle, 3, GLES20.GL_FLOAT, false, 20, triangleVertices)
        GLES20.glEnableVertexAttribArray(maPositionHandle)

        triangleVertices.position(3)
        GLES20.glVertexAttribPointer(maTextureHandle, 2, GLES20.GL_FLOAT, false, 20, triangleVertices)
        GLES20.glEnableVertexAttribArray(maTextureHandle)

        GLES20.glUniformMatrix4fv(muMVPMatrixHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(muSTMatrixHandle, 1, false, stMatrix, 0)
        GLES20.glUniform1f(muBrightnessHandle, readBuffer.brightness)
        GLES20.glUniform1f(muContrastHandle, readBuffer.contrast)
        GLES20.glUniform1f(muSaturationHandle, readBuffer.saturation)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (textureId != 0) {
            GLES20.glBindTexture(36197, textureId) // GL_TEXTURE_EXTERNAL_OES
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    private fun updateMatrix() {
        RenderGeometryCalculator.computeMvpMatrix(
            outMvpMatrix = mvpMatrix,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            logicalScreenWidth = viewportWidth,
            logicalScreenHeight = viewportHeight,
            transforms = readBuffer,
            hardwareCalibrationOffset = hardwareCalibrationOffset,
            scratchProjectionMatrix = projectionMatrix,
            scratchViewMatrix = viewMatrix
        )
        isViewportOccluded = RenderGeometryCalculator.isViewportFullyOccluded(
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            logicalScreenWidth = viewportWidth,
            logicalScreenHeight = viewportHeight,
            transforms = readBuffer,
            hardwareCalibrationOffset = hardwareCalibrationOffset
        )
    }

    private fun initGL(outputSurfaceTexture: SurfaceTexture) {
        egl = EGLContext.getEGL() as EGL10
        eglDisplay = egl!!.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)

        val version = IntArray(2)
        if (!egl!!.eglInitialize(eglDisplay, version)) {
            throw IllegalStateException("eglInitialize failed")
        }

        val configLadder = listOf(
            // Tier 1: Preferred RGBA8888 without depth/stencil
            intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 0,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, 4,
                EGL10.EGL_NONE
            ),
            // Tier 2: RGB565 without alpha/depth/stencil
            intArrayOf(
                EGL10.EGL_RED_SIZE, 5,
                EGL10.EGL_GREEN_SIZE, 6,
                EGL10.EGL_BLUE_SIZE, 5,
                EGL10.EGL_ALPHA_SIZE, 0,
                EGL10.EGL_DEPTH_SIZE, 0,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, 4,
                EGL10.EGL_NONE
            ),
            // Tier 3: Relaxed No-Alpha (permits mandatory depth/stencil on ANGLE/SwiftShader/virgl)
            intArrayOf(
                EGL10.EGL_ALPHA_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, 4,
                EGL10.EGL_NONE
            ),
            // Tier 4: Last-resort ES2 config with EGL_DONT_CARE caveat
            intArrayOf(
                EGL10.EGL_CONFIG_CAVEAT, EGL10.EGL_DONT_CARE,
                EGL10.EGL_RENDERABLE_TYPE, 4,
                EGL10.EGL_NONE
            )
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfig = IntArray(1)
        var chosenConfig: EGLConfig? = null

        for (spec in configLadder) {
            numConfig[0] = 0
            configs[0] = null
            if (egl!!.eglChooseConfig(eglDisplay, spec, configs, 1, numConfig) && numConfig[0] > 0) {
                chosenConfig = configs[0]
                if (chosenConfig != null) break
            }
        }

        val config: EGLConfig = chosenConfig ?: run {
            val vendor = egl!!.eglQueryString(eglDisplay, EGL10.EGL_VENDOR)
            val eglVer = egl!!.eglQueryString(eglDisplay, EGL10.EGL_VERSION)
            val totalConfigs = IntArray(1)
            egl!!.eglGetConfigs(eglDisplay, null, 0, totalConfigs)
            FileLogger.e(
                tag,
                "EGL config ladder exhausted (vendor=$vendor, version=$eglVer, totalConfigs=${totalConfigs[0]})"
            )
            throw IllegalStateException("Unable to find a suitable EGL config for preview")
        }

        val attribList = intArrayOf(0x3098, 2, EGL10.EGL_NONE)
        eglContext = egl!!.eglCreateContext(eglDisplay, config, EGL10.EGL_NO_CONTEXT, attribList)
        if (eglContext == null || eglContext == EGL10.EGL_NO_CONTEXT) {
            throw IllegalStateException("eglCreateContext failed")
        }

        eglSurface = egl!!.eglCreateWindowSurface(eglDisplay, config, outputSurfaceTexture, null)
        if (eglSurface == null || eglSurface == EGL10.EGL_NO_SURFACE) {
            throw IllegalStateException("eglCreateWindowSurface failed")
        }

        if (!egl!!.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw IllegalStateException("eglMakeCurrent failed")
        }

        if (viewportWidth > 0 && viewportHeight > 0) {
            GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
            viewportChanged = false
        }
        isPendingMatrixUpdate = true

        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        egl!!.eglSwapBuffers(eglDisplay, eglSurface)

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]

        GLES20.glBindTexture(36197, textureId)
        GLES20.glTexParameterf(36197, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST.toFloat())
        GLES20.glTexParameterf(36197, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR.toFloat())

        inputSurfaceTexture = SurfaceTexture(textureId).apply {
            setOnFrameAvailableListener {
                hasPendingFrame.set(true)
                renderSignal.trySend(Unit)
            }
        }
        videoSurface = Surface(inputSurfaceTexture)
        videoSurfaceDeferred.complete(videoSurface)

        programId = RenderShaders.createProgram()

        maPositionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        maTextureHandle = GLES20.glGetAttribLocation(programId, "aTextureCoord")
        muMVPMatrixHandle = GLES20.glGetUniformLocation(programId, "uMVPMatrix")
        muSTMatrixHandle = GLES20.glGetUniformLocation(programId, "uSTMatrix")
        muBrightnessHandle = GLES20.glGetUniformLocation(programId, "uBrightness")
        muContrastHandle = GLES20.glGetUniformLocation(programId, "uContrast")
        muSaturationHandle = GLES20.glGetUniformLocation(programId, "uSaturation")

        val sTextureHandle = GLES20.glGetUniformLocation(programId, "sTexture")
        GLES20.glUseProgram(programId)
        if (sTextureHandle != -1) {
            GLES20.glUniform1i(sTextureHandle, 0)
        }

        ambientBackdrop.initGL(programId)
    }

    private fun releaseGL() {
        ambientBackdrop.release(recycleBitmaps = true)
        if (eglDisplay !== EGL10.EGL_NO_DISPLAY) {
            egl?.eglMakeCurrent(eglDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
            if (eglSurface !== EGL10.EGL_NO_SURFACE) {
                egl?.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext !== EGL10.EGL_NO_CONTEXT) {
                egl?.eglDestroyContext(eglDisplay, eglContext)
            }
            egl?.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL10.EGL_NO_DISPLAY
        eglContext = EGL10.EGL_NO_CONTEXT
        eglSurface = EGL10.EGL_NO_SURFACE
        videoSurface?.release()
        inputSurfaceTexture?.release()
        videoSurface = null
        inputSurfaceTexture = null

        if (!videoSurfaceDeferred.isCompleted) {
            videoSurfaceDeferred.complete(null)
        }
        videoSurfaceDeferred = CompletableDeferred()
    }


}
