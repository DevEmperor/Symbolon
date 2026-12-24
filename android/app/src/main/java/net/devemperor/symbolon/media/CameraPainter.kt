package net.devemperor.symbolon.media

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Draws what the camera sees onto surfaces, turned and cut as somebody wants it. Everything on one thread. */
class CameraPainter {
    /** A place to draw on. */
    class Target internal constructor(internal val surface: EGLSurface, val width: Int, val height: Int)

    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: android.opengl.EGLContext
    /** OpenGL needs a surface even while nothing is drawn. */
    private val idle: EGLSurface
    private val program: Int
    private val texture: Int
    private val corners = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /** The camera writes into this one. */
    val input: SurfaceTexture

    init {
        check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "no EGL" }
        // what an encoder can take, if the phone knows of such a difference
        config = listOf(intArrayOf(EGLExt.EGL_RECORDABLE_ANDROID, 1), intArrayOf()).firstNotNullOfOrNull { more ->
            val found = arrayOfNulls<EGLConfig>(1)
            val wishes = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, *more, EGL14.EGL_NONE,
            )
            found.takeIf { EGL14.eglChooseConfig(display, wishes, 0, it, 0, 1, IntArray(1), 0) }?.get(0)
        } ?: error("no EGL configuration")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "no OpenGL" }
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 a; varying vec2 at; void main() { gl_Position = vec4(a.xy, 0.0, 1.0); at = a.zw; }"))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying highp vec2 at; uniform samplerExternalOES eye; void main() { gl_FragColor = texture2D(eye, at); }"))
            GLES20.glBindAttribLocation(it, 0, "a")
            GLES20.glLinkProgram(it)
        }
        texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for ((what, value) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE))
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, what, value)
        input = SurfaceTexture(texture)
    }

    private fun shader(kind: Int, text: String) = GLES20.glCreateShader(kind).also {
        GLES20.glShaderSource(it, text)
        GLES20.glCompileShader(it)
    }

    /** Null if the surface is already gone. */
    fun target(surface: Surface, width: Int, height: Int): Target? {
        val made = runCatching { EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0) }.getOrNull()
        return if (made == null || made == EGL14.EGL_NO_SURFACE) null else Target(made, width, height)
    }

    fun forget(target: Target?) {
        EGL14.eglMakeCurrent(display, idle, idle, context)
        if (target != null) EGL14.eglDestroySurface(display, target.surface)
    }

    /** [time] in nanoseconds, or null if it does not matter. False if the surface does not take it. */
    fun draw(target: Target, place: FloatArray, time: Long?): Boolean {
        if (!EGL14.eglMakeCurrent(display, target.surface, target.surface, context)) return false
        // the preview on the phone must not hold up the picture for the PC
        if (time == null) EGL14.eglSwapInterval(display, 0)
        GLES20.glViewport(0, 0, target.width, target.height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        corners.position(0)
        corners.put(place).position(0)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (time != null) EGLExt.eglPresentationTimeANDROID(display, target.surface, time)
        return EGL14.eglSwapBuffers(display, target.surface)
    }

    fun close() {
        input.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}
