package dev.cxo.filmpack.app

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES31 as GL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/** A bounded, synchronous compute pass. The owner serializes calls and keeps the
 * working input intact until readback succeeds. No UI EGL state is retained. */
internal class LensGpu private constructor(private val width: Int, private val height: Int) : AutoCloseable {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private val buffers = IntArray(1)
    private val textures = IntArray(1)
    private var closed = false
    private var rendererName = ""
    private val bytes = width * height * 8
    private fun initialize(input: ByteBuffer) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, null, 0, null, 0)) { "EGL initialize" }
        val choices = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE
        ), 0, choices, 0, 1, count, 0) && count[0] > 0) { "No ES3 config" }
        context = EGL14.eglCreateContext(display, choices[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "No ES3 context" }
        surface = EGL14.eglCreatePbufferSurface(display, choices[0],
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE) { "No EGL surface" }
        current {
            rendererName = GL.glGetString(GL.GL_RENDERER) ?: "unknown"
            val minor = IntArray(1)
            GL.glGetIntegerv(GL.GL_MINOR_VERSION, minor, 0)
            val major = IntArray(1)
            GL.glGetIntegerv(GL.GL_MAJOR_VERSION, major, 0)
            check(major[0] > 3 || major[0] == 3 && minor[0] >= 1) { "OpenGL ES 3.1 required" }
            val shader = GL.glCreateShader(GL.GL_COMPUTE_SHADER)
            try {
                GL.glShaderSource(shader, LENS_SHADER)
                GL.glCompileShader(shader)
                val status = IntArray(1)
                GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, status, 0)
                check(status[0] != 0) { "Lens shader: ${GL.glGetShaderInfoLog(shader)}" }
                program = GL.glCreateProgram()
                GL.glAttachShader(program, shader)
                GL.glLinkProgram(program)
                GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
                check(status[0] != 0) { "Lens link: ${GL.glGetProgramInfoLog(program)}" }
            } finally { GL.glDeleteShader(shader) }
            GL.glGenTextures(1, textures, 0)
            GL.glBindTexture(GL.GL_TEXTURE_2D, textures[0])
            for (key in listOf(GL.GL_TEXTURE_MIN_FILTER, GL.GL_TEXTURE_MAG_FILTER))
                GL.glTexParameteri(GL.GL_TEXTURE_2D,key,GL.GL_LINEAR)
            for (key in listOf(GL.GL_TEXTURE_WRAP_S, GL.GL_TEXTURE_WRAP_T))
                GL.glTexParameteri(GL.GL_TEXTURE_2D,key,GL.GL_CLAMP_TO_EDGE)
            GL.glTexImage2D(GL.GL_TEXTURE_2D,0,GL.GL_RGBA16F,width,height,0,GL.GL_RGBA,GL.GL_FLOAT,input)
            GL.glGenBuffers(1,buffers,0)
            GL.glBindBuffer(GL.GL_SHADER_STORAGE_BUFFER,buffers[0])
            GL.glBufferData(GL.GL_SHADER_STORAGE_BUFFER,bytes,null,GL.GL_STREAM_READ)
            checkGl()
            android.util.Log.i("DepthLab","$rendererName ${width}x$height")
        }
    }

    fun render(focus: Float, radius: Float, lens: Lens, quick: Boolean, cancelled: () -> Boolean,
               top: Int = 0, fullHeight: Int = height, pad: Int = 0, count: Int = height,
               upload: ByteBuffer? = null, orientation: Int = 1,
               consume: (java.nio.ShortBuffer) -> Unit) {
        check(!closed)
        current {
            checkCancellation(cancelled)
            GL.glUseProgram(program)
            GL.glBindTexture(GL.GL_TEXTURE_2D,textures[0])
            GL.glBindBufferBase(GL.GL_SHADER_STORAGE_BUFFER,0,buffers[0])
            fun loc(name:String) = GL.glGetUniformLocation(program,name)
            if (upload != null) GL.glTexSubImage2D(GL.GL_TEXTURE_2D,0,0,0,width,height,GL.GL_RGBA,GL.GL_FLOAT,upload)
            GL.glUniform2i(loc("sizePx"),width,height)
            GL.glUniform4i(loc("stripe"),top,fullHeight,pad,count)
            GL.glUniform1i(loc("orientation"),orientation)
            GL.glUniform1i(loc("taps"),if (quick) 20 else 56)
            GL.glUniform1f(loc("focusDepth"),focus)
            GL.glUniform1f(loc("maxRadius"),radius)
            GL.glUniform1f(loc("catEye"),lens.cat)
            GL.glUniform1f(loc("swirl"),lens.swirl)
            GL.glUniform1f(loc("boost"),lens.boost)
            GL.glUniform1f(loc("chromatic"),lens.chromatic)
            GL.glUniform1f(loc("blades"),lens.blades)
            GL.glUniform1f(loc("roundness"),lens.roundness)
            GL.glUniform1f(loc("ring"),lens.ring)
            GL.glDispatchCompute((width+7)/8,(count+7)/8,1)
            GL.glMemoryBarrier(GL.GL_BUFFER_UPDATE_BARRIER_BIT or GL.GL_SHADER_STORAGE_BARRIER_BIT)
            val fence = GL.glFenceSync(GL.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            check(fence != 0L) { "GPU fence failed" }
            try {
                val deadline = System.nanoTime() + 5_000_000_000L
                while (true) {
                    checkCancellation(cancelled)
                    val status = GL.glClientWaitSync(fence, GL.GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000L)
                    if (status == GL.GL_ALREADY_SIGNALED || status == GL.GL_CONDITION_SATISFIED) break
                    check(status != GL.GL_WAIT_FAILED && System.nanoTime() < deadline) { "GPU wait failed or timed out" }
                }
            } finally { GL.glDeleteSync(fence) }
            checkGl()
            GL.glBindBuffer(GL.GL_SHADER_STORAGE_BUFFER,buffers[0])
            val mapped = GL.glMapBufferRange(GL.GL_SHADER_STORAGE_BUFFER,0,bytes,GL.GL_MAP_READ_BIT)
                as? ByteBuffer ?: error("Lens readback unavailable")
            try { consume(mapped.order(ByteOrder.nativeOrder()).asShortBuffer()) }
            finally { check(GL.glUnmapBuffer(GL.GL_SHADER_STORAGE_BUFFER)) }
            checkGl()
        }
    }

    private inline fun <T> current(block: () -> T): T {
        val oldDisplay = EGL14.eglGetCurrentDisplay()
        val oldContext = EGL14.eglGetCurrentContext()
        val oldRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        val oldDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "EGL make current failed" }
        try { return block() }
        finally {
            val restored = if (oldDisplay != EGL14.EGL_NO_DISPLAY)
                EGL14.eglMakeCurrent(oldDisplay, oldDraw, oldRead, oldContext)
            else EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            check(restored) { "EGL restore failed" }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) current {
                GL.glDeleteTextures(1,textures,0)
                GL.glDeleteBuffers(buffers.size, buffers, 0)
                if (program != 0) GL.glDeleteProgram(program)
            }
        } finally {
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (display != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display)
        }
    }

    companion object {
        fun create(w: Int, h: Int, input: ByteBuffer) = LensGpu(w,h).also { instance ->
            try { instance.initialize(input) }
            catch (failure: Exception) {
                runCatching { instance.close() }
                throw failure
            }
        }
        private fun checkGl() { check(GL.glGetError() == GL.GL_NO_ERROR) { "OpenGL output error" } }
        private fun checkCancellation(cancelled: () -> Boolean) {
            if (Thread.currentThread().isInterrupted || cancelled()) throw CancellationException("已取消")
        }
    }
}
