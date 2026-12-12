package com.sakib.mymoviehouse.ui.player

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import com.sakib.mymoviehouse.ui.VideoEqState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * GPU real-time video color, gamma, hue & unsharp-mask applier targeting the active TextureView
 * inside either Media3 PlayerView or LibVLC VLCVideoLayout.
 * Works identically whether playback is active or paused.
 */
object VideoColorEffectApplier {

    private const val AGSL_COLOR_SHADER = """
        uniform shader content;
        uniform float uBrightness;
        uniform float uContrast;
        uniform float uSaturation;
        uniform float uGamma;
        uniform float uHueRad;
        uniform float uSharpness;

        half4 main(float2 fragCoord) {
            half4 base = content.eval(fragCoord);
            float3 rgb = float3(base.rgb);

            if (uSharpness > 0.005) {
                float3 n0 = float3(content.eval(fragCoord + float2(1.0, 0.0)).rgb);
                float3 n1 = float3(content.eval(fragCoord + float2(-1.0, 0.0)).rgb);
                float3 n2 = float3(content.eval(fragCoord + float2(0.0, 1.0)).rgb);
                float3 n3 = float3(content.eval(fragCoord + float2(0.0, -1.0)).rgb);
                float3 blur = (n0 + n1 + n2 + n3) * 0.25;
                rgb = rgb + (rgb - blur) * (uSharpness * 1.4);
            }

            // Brightness
            rgb = rgb * uBrightness;

            // Contrast around mid-gray
            rgb = (rgb - 0.5) * uContrast + 0.5;

            // Saturation (Rec.709 luminance)
            float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
            rgb = mix(float3(luma), rgb, uSaturation);

            // Hue rotation around (1,1,1)/sqrt(3)
            if (abs(uHueRad) > 0.001) {
                float c = cos(uHueRad);
                float s = sin(uHueRad);
                float3 k = float3(0.57735027);
                rgb = rgb * c + cross(k, rgb) * s + k * dot(k, rgb) * (1.0 - c);
            }

            // Gamma correction (gamma < 1 brightens midtones, > 1 deepens contrast)
            rgb = max(rgb, float3(0.0));
            if (abs(uGamma - 1.0) > 0.005) {
                float invG = 1.0 / clamp(uGamma, 0.1, 10.0);
                rgb = pow(rgb, float3(invG));
            }

            rgb = clamp(rgb, 0.0, 1.0);
            return half4(rgb * base.a, base.a);
        }
    """

    fun findTextureView(root: View?): TextureView? {
        if (root == null) return null
        if (root is TextureView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findTextureView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    fun applyToContainer(container: ViewGroup?, state: VideoEqState) {
        if (container == null) return
        val tv = findTextureView(container)
        val target: View = tv ?: container
        applyToView(target, state)
    }

    fun applyToTextureView(textureView: TextureView, state: VideoEqState) {
        applyToView(textureView, state)
    }

    fun applyToView(view: View, state: VideoEqState) {
        if (state.isNeutral) {
            clearEffects(view)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val appliedAgsl = runCatching {
                applyAgslShader(view, state)
            }.isSuccess
            if (appliedAgsl) {
                view.invalidate()
                return
            }
        }

        val matrix = buildColorMatrix(state)
        val filter = ColorMatrixColorFilter(matrix)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(RenderEffect.createColorFilterEffect(filter))
        } else {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = filter }
            view.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        }
        view.invalidate()
    }

    private fun clearEffects(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
        }
        view.setLayerType(View.LAYER_TYPE_NONE, null)
        view.invalidate()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun applyAgslShader(view: View, state: VideoEqState) {
        val shader = RuntimeShader(AGSL_COLOR_SHADER).apply {
            setFloatUniform("uBrightness", state.brightnessFloat)
            setFloatUniform("uContrast", state.contrastFloat)
            setFloatUniform("uSaturation", state.saturationFloat)
            setFloatUniform("uGamma", state.gammaFloat)
            setFloatUniform("uHueRad", (state.hueDegFloat * PI.toFloat()) / 180f)
            setFloatUniform("uSharpness", state.sharpnessFloat)
        }
        view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
    }

    private fun buildColorMatrix(state: VideoEqState): ColorMatrix {
        val cm = ColorMatrix()

        // 1. Hue rotation (luminance-preserving approximation)
        val hueRad = (state.hueDegFloat * PI) / 180.0
        if (kotlin.math.abs(hueRad) > 0.001) {
            val cosVal = cos(hueRad).toFloat()
            val sinVal = sin(hueRad).toFloat()
            val lumR = 0.213f
            val lumG = 0.715f
            val lumB = 0.072f
            val hueMat = ColorMatrix(
                floatArrayOf(
                    lumR + cosVal * (1 - lumR) + sinVal * (-lumR),
                    lumG + cosVal * (-lumG) + sinVal * (-lumG),
                    lumB + cosVal * (-lumB) + sinVal * (1 - lumB),
                    0f, 0f,

                    lumR + cosVal * (-lumR) + sinVal * (0.143f),
                    lumG + cosVal * (1 - lumG) + sinVal * (0.140f),
                    lumB + cosVal * (-lumB) + sinVal * (-0.283f),
                    0f, 0f,

                    lumR + cosVal * (-lumR) + sinVal * (-(1 - lumR)),
                    lumG + cosVal * (-lumG) + sinVal * (lumG),
                    lumB + cosVal * (1 - lumB) + sinVal * (lumB),
                    0f, 0f,

                    0f, 0f, 0f, 1f, 0f,
                )
            )
            cm.postConcat(hueMat)
        }

        // 2. Saturation
        val sat = state.saturationFloat
        if (kotlin.math.abs(sat - 1f) > 0.005f) {
            val satMat = ColorMatrix().apply { setSaturation(sat) }
            cm.postConcat(satMat)
        }

        // 3. Brightness, Contrast & linearized Gamma offset for API < 33
        val b = state.brightnessFloat
        val c = state.contrastFloat
        val gammaShift = (1f - state.gammaFloat) * 32f
        val scale = b * c
        val translate = 128f * (1f - c) + gammaShift
        val bcMat = ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, translate,
                0f, scale, 0f, 0f, translate,
                0f, 0f, scale, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        cm.postConcat(bcMat)
        return cm
    }
}
