package app.iduanju.ui.player

import android.app.Activity
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.exoplayer.ExoPlayer
import java.lang.ref.WeakReference

/** SDR-to-HDR tone mapping; AI super-resolution / sharpening is intentionally not part of this effect. */
@UnstableApi
class VideoEnhanceEffect(@Volatile var sdrToHdr: Boolean = false) : GlEffect {
    @Volatile internal var sourceIsNativeHdr = false
    @Volatile private var program: ToneMapShaderProgram? = null
    private var fallbackView: WeakReference<TextureView>? = null
    val framesProcessed: Long get() = program?.framesProcessed ?: 0L

    @Synchronized
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        ToneMapShaderProgram(useHdr, this).also { program = it }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false

    @Synchronized
    private fun releaseProgram(released: ToneMapShaderProgram) {
        if (program === released) program = null
    }

    @RequiresApi(31)
    internal fun setFallback(view: TextureView?, renderEffect: RenderEffect?) {
        val previous = fallbackView?.get()
        if (previous != null && previous !== view) previous.setRenderEffect(null)
        view?.setRenderEffect(renderEffect)
        fallbackView = if (view != null && renderEffect != null) WeakReference(view) else null
    }

    private class ToneMapShaderProgram(
        private val useHdr: Boolean,
        private val owner: VideoEnhanceEffect,
    ) : BaseGlShaderProgram(useHdr, 1) {
        @Volatile var framesProcessed = 0L
            private set
        private val texelSize = FloatArray(2)
        private val glProgram = try {
            GlProgram(VERTEX_SHADER, FRAGMENT_SHADER).apply {
                setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            texelSize[0] = 1f / inputWidth
            texelSize[1] = 1f / inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                val nativeHdr = useHdr || owner.sourceIsNativeHdr
                glProgram.use()
                glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                glProgram.setFloatsUniform("uTexelSize", texelSize)
                glProgram.setFloatUniform("uItm", if (!nativeHdr && owner.sdrToHdr) 1f else 0f)
                glProgram.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
                if (++framesProcessed == 1L && Build.VERSION.SDK_INT >= 31) {
                    mainHandler.post { if (owner.framesProcessed != 0L) owner.setFallback(null, null) }
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            try {
                super.release()
                glProgram.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            } finally {
                owner.releaseProgram(this)
            }
        }
    }
}

private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

private const val VERTEX_SHADER = """
    #version 100
    attribute vec4 aFramePosition;
    varying vec2 vTexSamplingCoord;
    void main() { gl_Position = aFramePosition; vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5; }
"""

private const val TONE_MAP_BODY = """
    const float3 LUMA = float3(0.2126, 0.7152, 0.0722);

    float3 toneMap(float2 uv, float2 pixel, float3 e) {
        float2 st = uTexelSize;
        float3 a = sampleRgb(uv + float2(-st.x, -st.y));
        float3 b = sampleRgb(uv + float2( 0.0,  -st.y));
        float3 c = sampleRgb(uv + float2( st.x, -st.y));
        float3 d = sampleRgb(uv + float2(-st.x,  0.0 ));
        float3 f = sampleRgb(uv + float2( st.x,  0.0 ));
        float3 g = sampleRgb(uv + float2(-st.x,  st.y));
        float3 h = sampleRgb(uv + float2( 0.0,   st.y));
        float3 i = sampleRgb(uv + float2( st.x,  st.y));
        float3 axial = b + d + f + h;
        float3 diag = a + c + g + i;
        float yA = dot(a, LUMA), yB = dot(b, LUMA), yC = dot(c, LUMA);
        float yD = dot(d, LUMA), yE = dot(e, LUMA), yF = dot(f, LUMA);
        float yG = dot(g, LUMA), yH = dot(h, LUMA), yI = dot(i, LUMA);
        float mnCross = min(yE, min(min(yB, yH), min(yD, yF)));
        float mxCross = max(yE, max(max(yB, yH), max(yD, yF)));
        float mnY = min(mnCross, min(min(yA, yC), min(yG, yI)));
        float mxY = max(mxCross, max(max(yA, yC), max(yG, yI)));
        float contrast = mxY - mnY;
        float flatBand = 1.0 - smoothstep(0.004, 0.016, contrast);
        float dither = fract(52.9829189 * fract(dot(floor(pixel), float2(0.06711056, 0.00583715))));
        float3 rgb = e + (dither - 0.5) * (flatBand / 255.0);
        if (uItm > 0.5) {
            float y = clamp(dot(rgb, LUMA), 0.0, 1.0);
            float toe = mix(0.62, 1.0, smoothstep(0.0, 0.18, y));
            float shoulder = smoothstep(0.22, 0.55, y) * (1.0 - smoothstep(0.65, 1.0, y));
            float3 blur3x3 = (4.0 * e + 2.0 * axial + diag) * 0.0625;
            float3 recovery = (e - blur3x3) * (0.45 * smoothstep(0.22, 0.75, y));
            float vibrance = 1.0 + 0.22 * smoothstep(0.12, 0.40, y);
            float saturation = mix(vibrance, 0.80, smoothstep(0.88, 1.0, y));
            rgb = y * (toe + 0.22 * shoulder) + (rgb - y) * saturation + recovery;
        }
        return clamp(rgb, 0.0, 1.0);
    }
"""

private const val FRAGMENT_SHADER = """
    #version 100
    precision highp float;
    #define float2 vec2
    #define float3 vec3
    uniform sampler2D uTexSampler;
    varying vec2 vTexSamplingCoord;
    uniform float2 uTexelSize;
    uniform float uItm;
    vec3 sampleRgb(vec2 uv) { return texture2D(uTexSampler, uv).rgb; }
    $TONE_MAP_BODY
    void main() {
        vec4 center = texture2D(uTexSampler, vTexSamplingCoord);
        gl_FragColor = center;
        if (uItm > 0.5) gl_FragColor.rgb = toneMap(vTexSamplingCoord, gl_FragCoord.xy, center.rgb);
    }
"""

private const val TEXTURE_SHADER = """
    uniform shader video;
    uniform float2 uTexelSize;
    uniform float uItm;
    float3 sampleRgb(float2 xy) { return float3(video.eval(xy).rgb); }
    $TONE_MAP_BODY
    half4 main(float2 xy) {
        half4 center = video.eval(xy);
        if (center.a <= 0.0) return center;
        half3 rgb = half3(toneMap(xy, xy, float3(center.rgb)));
        return half4(min(rgb, half3(center.a)), center.a);
    }
"""

@RequiresApi(33)
private fun textureEffect(hdr: Boolean): RenderEffect? = runCatching {
    val shader = RuntimeShader(TEXTURE_SHADER).apply {
        setFloatUniform("uTexelSize", 1.35f, 1.35f)
        setFloatUniform("uItm", if (hdr) 1f else 0f)
    }
    RenderEffect.createRuntimeShaderEffect(shader, "video")
}.onFailure { Log.w("IDJ", "Could not create TextureView tone-mapping shader", it) }.getOrNull()

@RequiresApi(31)
private fun colorFallbackEffect(hdr: Boolean): RenderEffect {
    val contrast = if (hdr) 1.14f else 1f
    val offset = (1f - contrast) * 127.5f
    val saturation = if (hdr) 1.22f else 1f
    val matrix = ColorMatrix().apply {
        setSaturation(saturation)
        postConcat(ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, offset,
            0f, contrast, 0f, 0f, offset,
            0f, 0f, contrast, 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
}

@OptIn(UnstableApi::class)
fun syncWindowAndFallback(activity: Activity?, textureView: TextureView?, effect: VideoEnhanceEffect, isNativeHdr: Boolean) {
    effect.sourceIsNativeHdr = isNativeHdr
    val hdr = effect.sdrToHdr && !isNativeHdr
    applyWindowColorMode(activity?.window, hdr || isNativeHdr)
    if (Build.VERSION.SDK_INT >= 31) {
        val active = textureView != null && !isNativeHdr && hdr && effect.framesProcessed == 0L &&
            textureView.width > 0 && textureView.height > 0
        val fallback = if (!active) null
        else if (Build.VERSION.SDK_INT >= 33) textureEffect(hdr)
        else colorFallbackEffect(hdr)
        effect.setFallback(textureView, fallback)
    }
}

@OptIn(UnstableApi::class)
fun clearWindowAndFallback(effect: VideoEnhanceEffect) {
    if (Build.VERSION.SDK_INT >= 31) effect.setFallback(null, null)
}

object PlayerPrefs {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("idj_player_prefs", Context.MODE_PRIVATE)
    fun getSpeed(ctx: Context): Float = prefs(ctx).getFloat("playback_speed", 1f).coerceIn(0.5f, 3f)
    fun setSpeed(ctx: Context, speed: Float) = prefs(ctx).edit().putFloat("playback_speed", speed).apply()
    fun getSdrToHdr(ctx: Context): Boolean = prefs(ctx).getBoolean("sdr_to_hdr", false)
    fun setSdrToHdr(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("sdr_to_hdr", on).apply()
    fun getFillMode(ctx: Context): Boolean = prefs(ctx).getBoolean("fill_mode", false)
    fun setFillMode(ctx: Context, fill: Boolean) = prefs(ctx).edit().putBoolean("fill_mode", fill).apply()
    fun getAmbientLevel(ctx: Context): Int {
        val p = prefs(ctx)
        if (p.contains("ambient_level")) return p.getInt("ambient_level", 2).coerceIn(0, 4)
        return if (p.getBoolean("ambient_mode", true)) 2 else 0
    }
    fun setAmbientLevel(ctx: Context, level: Int) {
        val clamped = level.coerceIn(0, 4)
        prefs(ctx).edit().putInt("ambient_level", clamped).putBoolean("ambient_mode", clamped > 0).apply()
    }
    /** 播完连刷推荐: after the final episode, continue with a recommended drama. */
    fun getAutoContinueNextDrama(ctx: Context): Boolean = prefs(ctx).getBoolean("auto_continue_next_drama", true)
    fun setAutoContinueNextDrama(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("auto_continue_next_drama", on).apply()
    fun getAutoNext(ctx: Context): Boolean = prefs(ctx).getBoolean("auto_next", true)
    fun setAutoNext(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("auto_next", on).apply()
    fun getDoubleTapSeek(ctx: Context): Boolean = prefs(ctx).getBoolean("double_tap_seek", false)
    fun setDoubleTapSeek(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("double_tap_seek", on).apply()
    fun getBackgroundPlay(ctx: Context): Boolean = prefs(ctx).getBoolean("background_play", false)
    fun setBackgroundPlay(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("background_play", on).apply()
    fun getPictureInPicture(ctx: Context): Boolean = prefs(ctx).getBoolean("picture_in_picture", false)
    fun setPictureInPicture(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean("picture_in_picture", enabled).apply()
    fun getFollowVideoOrientation(ctx: Context): Boolean = prefs(ctx).getBoolean("follow_video_orientation", true)
    fun setFollowVideoOrientation(ctx: Context, enabled: Boolean) = prefs(ctx).edit().putBoolean("follow_video_orientation", enabled).apply()
    fun getDanmaku(ctx: Context): Boolean = prefs(ctx).getBoolean("danmaku_on", true)
    fun setDanmaku(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("danmaku_on", on).apply()
    fun getAmbientMode(ctx: Context): Boolean = getAmbientLevel(ctx) > 0
    fun setAmbientMode(ctx: Context, on: Boolean) = setAmbientLevel(ctx, if (on) 2 else 0)
}

/** GPU SDR-to-HDR tone mapping of one player. The direct surface stays active unless tone mapping is requested. */
@OptIn(UnstableApi::class)
class VideoEnhancer(private val player: ExoPlayer, private val effect: VideoEnhanceEffect) {
    private var pipeline = false

    fun install(on: Boolean, live: Boolean) {
        if (!on && !pipeline) return
        val effects = if (on) listOf(effect) else emptyList()
        runCatching {
            val first = !pipeline
            pipeline = true
            player.setVideoEffects(effects)
            if (first && player.playbackState != androidx.media3.common.Player.STATE_IDLE) {
                player.stop()
                if (live) player.seekToDefaultPosition()
                player.prepare()
            }
        }.onFailure { Log.w("IDJ", "setVideoEffects failed", it) }
    }
}
