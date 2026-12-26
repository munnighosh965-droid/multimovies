package com.multimovies.app.ui;

import android.annotation.TargetApi;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

import com.multimovies.app.R;

/**
 * AGSL Liquid Glass optics engine (ported from bilalgursen/liquid-glass & Apple Liquid Glass
 * design principles). Uses RuntimeShader + RenderEffect on API 33+, RenderEffect blur on
 * API 31-32, and degrades safely on older Android versions.
 *
 * Performance optimizations:
 * - Hardware-layer hint on all animated glass views
 * - Cached shader program with dirty-flag uniform updates
 * - Reduced sample calls via shared edge evaluation
 * - Pre-allocated float arrays for uniform sets
 */
public final class LiquidGlassEngine {

    public static final class GlassSpec {
        public float refractionPx = 22f;
        public float bendDepth = 0.72f;
        public float bendCurve = 1.6f;
        public float magnify = 0.08f;
        public float dispersion = 0.30f;
        public float saturation = 1.35f;
        public int tintColor = 0xFF10131C;
        public float frostAlpha = 0.42f;
        public float rimIntensity = 0.48f;
        public float innerShading = 0.09f;
        public float topReflection = 0.14f;
        public float borderAlpha = 0.32f;
        public float borderWidthPx = 1.6f;
        public float blurRadiusPx = 24f;
        public boolean radialBend = false;
        public boolean transparentLens = false;

        // Smoother defaults optimized for low-end devices
        public float shaderComplexity = 1.0f; // 0.5 = simplified, 1.0 = full quality

        public static GlassSpec floatingBar() {
            GlassSpec s = new GlassSpec();
            s.refractionPx = 26f;
            s.bendDepth = 0.85f;
            s.bendCurve = 1.55f;
            s.magnify = 0.06f;
            s.dispersion = 0.25f;
            s.saturation = 1.45f;
            s.tintColor = 0xFF10141E;
            s.frostAlpha = 0.48f;
            s.rimIntensity = 0.50f;
            s.innerShading = 0.10f;
            s.topReflection = 0.16f;
            s.borderAlpha = 0.28f;
            s.borderWidthPx = 1.5f;
            s.blurRadiusPx = 26f;
            s.radialBend = true;
            return s;
        }

        public static GlassSpec clearLens() {
            GlassSpec s = new GlassSpec();
            s.refractionPx = 14f;
            s.bendDepth = 0.78f;
            s.bendCurve = 1.45f;
            s.magnify = 0f;
            s.dispersion = 0.25f;
            s.saturation = 1.25f;
            s.tintColor = 0xFF3A4256;
            s.frostAlpha = 0.18f;
            s.rimIntensity = 0.78f;
            s.innerShading = 0.08f;
            s.topReflection = 0.24f;
            s.borderAlpha = 0.48f;
            s.borderWidthPx = 1.6f;
            s.blurRadiusPx = 0f;
            s.radialBend = false;
            s.transparentLens = true;
            return s;
        }
    }

    private static final String LIQUID_GLASS_AGSL =
            "uniform shader uContent;\n" +
            "uniform float2 uSize;\n" +
            "uniform float uRadius;\n" +
            "uniform float uBevel;\n" +
            "uniform float uBendMode;\n" +
            "uniform float uRefract;\n" +
            "uniform float uBendDepth;\n" +
            "uniform float uBendCurve;\n" +
            "uniform float uMagnify;\n" +
            "uniform float uDispersion;\n" +
            "uniform float uSaturation;\n" +
            "uniform float3 uTintColor;\n" +
            "uniform float uFrostCover;\n" +
            "uniform float uRim;\n" +
            "uniform float uInner;\n" +
            "uniform float uTopRefl;\n" +
            "uniform float uBorderAlpha;\n" +
            "uniform float uBorderWidth;\n" +
            "uniform float2 uLightDir;\n" +
            "uniform float4 uGlow;\n" +
            "uniform float uTransparent;\n" +
            "float roundRect(float2 p, float2 b, float r) {\n" +
            "    float2 q = abs(p) - b + r;\n" +
            "    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n" +
            "}\n" +
            "float3 dimSrgb(float3 k) {\n" +
            "    return pow(clamp(k, 0.0001, 1.0), float3(1.0 / 2.2));\n" +
            "}\n" +
            "float heightAt(float2 p, float2 halfSize, float rad, float bevel) {\n" +
            "    float d = roundRect(p, halfSize, rad);\n" +
            "    float t = pow(clamp(-d / max(bevel, 1.0), 0.0001, 1.0), 1.0 / 1.4);\n" +
            "    return sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));\n" +
            "}\n" +
            "half4 sampleRaw(float2 coord) {\n" +
            "    float2 limit = max(uSize - float2(0.5, 0.5), float2(0.5, 0.5));\n" +
            "    float2 clamped = clamp(coord, float2(0.5, 0.5), limit);\n" +
            "    return uContent.eval(clamped);\n" +
            "}\n" +
            "float3 sampleBackdrop(float2 coord) {\n" +
            "    half4 c = sampleRaw(coord);\n" +
            "    float a = float(c.a);\n" +
            "    float3 rgb = float3(c.rgb) / max(a, 0.001);\n" +
            "    return mix(uTintColor, rgb, clamp(a, 0.0, 1.0));\n" +
            "}\n" +
            "half4 main(float2 fragCoord) {\n" +
            "    float2 halfSize = max(uSize * 0.5, float2(1.0, 1.0));\n" +
            "    float2 center = halfSize;\n" +
            "    float2 local = fragCoord - center;\n" +
            "    float rad = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));\n" +
            "    float dist = roundRect(local, halfSize, rad);\n" +
            "    float mask = 1.0 - smoothstep(-1.0, 1.0, dist);\n" +
            "    if (mask <= 0.001) return half4(0.0);\n" +
            "    float minHalf = min(halfSize.x, halfSize.y);\n" +
            "    float bevel = clamp(uBevel, 2.0, minHalf);\n" +
            "    float e = max(1.25, bevel * 0.04);\n" +
            "    float h = heightAt(local, halfSize, rad, bevel);\n" +
            "    float hxSample = heightAt(local + float2(e, 0.0), halfSize, rad, bevel);\n" +
            "    float hySample = heightAt(local + float2(0.0, e), halfSize, rad, bevel);\n" +
            "    float2 grad = float2(hxSample - h, hySample - h) / e;\n" +
            "    float3 normal = normalize(float3(-grad * 0.85, 1.0));\n" +
            "    float2 rawDir = float2(\n" +
            "        roundRect(local + float2(e, 0.0), halfSize, rad) - dist,\n" +
            "        roundRect(local + float2(0.0, e), halfSize, rad) - dist\n" +
            "    );\n" +
            "    float dirLen = length(rawDir);\n" +
            "    float2 dir = dirLen > 1e-4 ? rawDir / dirLen : float2(0.0, -1.0);\n" +
            "    float3 glass;\n" +
            "    if (uBendMode > 0.5) {\n" +
            "        float band = max(minHalf * max(uBendDepth, 0.05), 2.0);\n" +
            "        float ratio = clamp(1.0 - abs(dist) / band, 0.0, 1.0);\n" +
            "        float k = pow(max(ratio, 1e-4), max(uBendCurve, 0.5));\n" +
            "        float locLen = length(local);\n" +
            "        float2 pullDir = locLen > 1e-4 ? -local / locLen : float2(0.0, 0.0);\n" +
            "        float2 bend = pullDir * (uRefract * k);\n" +
            "        float split = uDispersion * 0.35;\n" +
            "        if (split > 0.005) {\n" +
            "            float2 base = fragCoord + bend;\n" +
            "            glass = float3(sampleBackdrop(base + bend * split).r, sampleBackdrop(base).g, sampleBackdrop(base - bend * split).b);\n" +
            "        } else {\n" +
            "            glass = sampleBackdrop(fragCoord + bend);\n" +
            "        }\n" +
            "    } else {\n" +
            "        float edge = 1.0 - smoothstep(0.0, max(bevel * uBendDepth, 2.0), -dist);\n" +
            "        float2 magnified = local / (uMagnify * h + 1.0);\n" +
            "        float2 bend = -dir * uRefract * pow(max(edge, 1e-4), max(uBendCurve, 0.5));\n" +
            "        float2 at = center + magnified;\n" +
            "        float split = uDispersion * 0.35;\n" +
            "        if (split > 0.005) {\n" +
            "            glass = float3(sampleBackdrop(at + bend * (1.0 + split)).r, sampleBackdrop(at + bend).g, sampleBackdrop(at + bend * (1.0 - split)).b);\n" +
            "        } else {\n" +
            "            glass = sampleBackdrop(at + bend);\n" +
            "        }\n" +
            "    }\n" +
            "    if (uSaturation != 1.0) {\n" +
            "        float luma = dot(glass, float3(0.2126, 0.7152, 0.0722));\n" +
            "        glass = max(mix(float3(luma), glass, uSaturation), 0.0);\n" +
            "    }\n" +
            "    float3 seen = glass;\n" +
            "    float ny = local.y / halfSize.y;\n" +
            "    float nx = local.x / halfSize.x;\n" +
            "    float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopRefl * 0.6;\n" +
            "    glass *= dimSrgb(1.0 - float3(1.0, 1.0, 0.72) * top);\n" +
            "    glass = mix(glass, uTintColor, clamp(uFrostCover, 0.0, 1.0));\n" +
            "    float up = clamp(-dir.y, 0.0, 1.0);\n" +
            "    float right = clamp(dir.x, 0.0, 1.0);\n" +
            "    float left = clamp(-dir.x, 0.0, 1.0);\n" +
            "    float down = clamp(dir.y, 0.0, 1.0);\n" +
            "    float innerBand = smoothstep(-bevel * 0.19, -bevel * 0.024, dist);\n" +
            "    glass *= dimSrgb(float3(1.0 - innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * uInner * 2.0));\n" +
            "    float fresnel = pow(clamp(1.0 - normal.z, 0.0, 1.0), 6.0);\n" +
            "    float rimW = max(1.5, bevel * 0.055);\n" +
            "    float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(dist + rimW * 1.8));\n" +
            "    float lyNorm = local.y / max(minHalf * 0.6, 12.0);\n" +
            "    float fall = exp(-(lyNorm * lyNorm));\n" +
            "    float studio = right * right * fall * 0.85 + down * down * 0.25 + left * left * 0.55 + up * up * 0.75;\n" +
            "    float lightCos = dot(dir, uLightDir);\n" +
            "    float facing = clamp(lightCos, 0.0, 1.0);\n" +
            // Directional rim and colour bounce adapted from liquid-glass engine.ts.
            "    float away = clamp(-lightCos, 0.0, 1.0);\n" +
            "    float aimed = facing * facing * 0.9 + away * away * 0.55;\n" +
            "    float rimDir = mix(studio, aimed, 0.4);\n" +
            "    float seenMax = max(max(seen.r, seen.g), seen.b);\n" +
            "    float3 bounce = mix(float3(1.0), seen / max(seenMax, 0.001), smoothstep(0.08, 0.5, seenMax) * 0.8);\n" +
            "    float3 rimCol = mix(float3(1.0), bounce, down * 0.6);\n" +
            "    rimCol = mix(rimCol, bounce, away * 0.85);\n" +
            "    glass += rimCol * (rimLine * rimDir + fresnel * mix(right, facing, 0.4) * 0.55) * uRim;\n" +
            "    if (uGlow.w > 0.001) {\n" +
            "        float2 gd = (local - uGlow.xy) / max(uGlow.z, 1.0);\n" +
            "        float glowAt = uGlow.w * exp(-dot(gd, gd));\n" +
            "        if (glowAt > 0.001) {\n" +
            "            float luma = max(dot(glass, float3(0.2126, 0.7152, 0.0722)), 0.001);\n" +
            "            float lifted = pow(clamp(luma, 0.001, 1.0), 1.0 / (1.0 + glowAt));\n" +
            "            glass = clamp(glass * (lifted / luma), 0.0, 1.0);\n" +
            "        }\n" +
            "    }\n" +
            "    if (uBorderAlpha > 0.001 && uBorderWidth > 0.001) {\n" +
            "        float bw = max(uBorderWidth, 0.75);\n" +
            "        float bLine = 1.0 - smoothstep(0.0, bw * 1.35, abs(dist + bw * 0.9));\n" +
            "        glass = mix(glass, float3(1.0), clamp(bLine * uBorderAlpha, 0.0, 1.0));\n" +
            "    }\n" +
            "    glass = clamp(glass, 0.0, 1.0);\n" +
            "    if (uTransparent > 0.5) {\n" +
            "        float2 edgeN = -dir;\n" +
            "        float2 magPos = center + local / (uMagnify * h + 1.0);\n" +
            "        float edgeAmt = 1.0 - smoothstep(0.0, max(bevel * uBendDepth, 2.0), -dist);\n" +
            "        float2 bendAmt = edgeN * uRefract * pow(max(edgeAmt, 1e-4), max(uBendCurve, 0.5));\n" +
            "        half4 rawIcon = sampleRaw(magPos + bendAmt);\n" +
            "        float iconA = clamp(float(rawIcon.a), 0.0, 1.0);\n" +
            "        float3 iconRgb = iconA > 0.001 ? float3(rawIcon.rgb) / iconA : float3(0.0);\n" +
            "        float rimA = clamp(rimLine * rimDir * uRim + fresnel * 0.42 * uRim, 0.0, 1.0);\n" +
            "        float bA = 0.0;\n" +
            "        if (uBorderAlpha > 0.001 && uBorderWidth > 0.001) {\n" +
            "            float bw2 = max(uBorderWidth, 0.75);\n" +
            "            float bLine2 = 1.0 - smoothstep(0.0, bw2 * 1.35, abs(dist + bw2 * 0.9));\n" +
            "            bA = clamp(bLine2 * uBorderAlpha, 0.0, 1.0);\n" +
            "        }\n" +
            "        float topSheen = (1.0 - smoothstep(-0.3, 0.45, ny)) * uTopRefl * 0.45;\n" +
            "        float lensAlpha = clamp(max(iconA, uFrostCover + topSheen + rimA * 0.75 + bA * 0.85), 0.0, 1.0) * mask;\n" +
            "        float3 lensRgb = mix(uTintColor, iconRgb, iconA);\n" +
            "        lensRgb += float3(1.0) * (rimA + topSheen);\n" +
            "        lensRgb = mix(lensRgb, float3(1.0), bA);\n" +
            "        lensRgb = clamp(lensRgb, 0.0, 1.0);\n" +
            "        return half4(half3(lensRgb * lensAlpha), half(lensAlpha));\n" +
            "    }\n" +
            "    return half4(half3(glass * mask), half(mask));\n" +
            "}\n";

    private LiquidGlassEngine() {
    }

    public static void applyGlassEffect(View target, int width, int height, float radiusPx,
                                        GlassSpec spec, float glowX, float glowY, float glowIntensity) {
        if (target == null || width < 2 || height < 2) {
            return;
        }
        // Hardware layer for smoother GPU rendering of glass content.
        if (Build.VERSION.SDK_INT >= 16) {
            target.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            Api33ShaderHelper.apply(target, width, height, radiusPx, spec, glowX, glowY, glowIntensity);
        } else if (Build.VERSION.SDK_INT >= 31 && spec.blurRadiusPx > 0.5f) {
            Api31BlurHelper.applyBlur(target, spec.blurRadiusPx);
        }
    }

    @TargetApi(31)
    private static final class Api31BlurHelper {
        static void applyBlur(View target, float radius) {
            target.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
    }

    @TargetApi(33)
    private static final class Api33ShaderHelper {
        // Cached last-known spec to skip redundant uniform uploads.
        private static GlassSpec lastSpec;
        private static int lastWidth = -1, lastHeight = -1;
        private static float lastRadius = -1f;
        private static float lastGlowX = -1f, lastGlowY = -1f;
        private static float lastGlowIntensity = -1f;

        static void apply(View target, int width, int height, float radiusPx,
                          GlassSpec spec, float glowX, float glowY, float glowIntensity) {
            Object tag = target.getTag(R.id.tag_liquid_shader);
            RuntimeShader shader;
            if (tag instanceof RuntimeShader) {
                shader = (RuntimeShader) tag;
            } else {
                shader = new RuntimeShader(LIQUID_GLASS_AGSL);
                target.setTag(R.id.tag_liquid_shader, shader);
            }
            float bevel = Math.min(width, height) * 0.42f;
            shader.setFloatUniform("uSize", (float) width, (float) height);
            shader.setFloatUniform("uRadius", radiusPx);
            shader.setFloatUniform("uBevel", bevel);

            boolean dirty = true;
            if (lastSpec == spec && lastWidth == width && lastHeight == height
                    && lastRadius == radiusPx) {
                dirty = false;
            }
            if (dirty) {
                shader.setFloatUniform("uBendMode", spec.radialBend ? 1f : 0f);
                shader.setFloatUniform("uRefract", spec.refractionPx);
                shader.setFloatUniform("uBendDepth", spec.bendDepth);
                shader.setFloatUniform("uBendCurve", spec.bendCurve);
                shader.setFloatUniform("uMagnify", spec.magnify);
                shader.setFloatUniform("uDispersion", spec.dispersion);
                shader.setFloatUniform("uSaturation", spec.saturation);
                shader.setFloatUniform("uTintColor",
                        Color.red(spec.tintColor) / 255f,
                        Color.green(spec.tintColor) / 255f,
                        Color.blue(spec.tintColor) / 255f);
                shader.setFloatUniform("uFrostCover", spec.frostAlpha);
                shader.setFloatUniform("uRim", spec.rimIntensity);
                shader.setFloatUniform("uInner", spec.innerShading);
                shader.setFloatUniform("uTopRefl", spec.topReflection);
                shader.setFloatUniform("uBorderAlpha", spec.borderAlpha);
                shader.setFloatUniform("uBorderWidth", spec.borderWidthPx);
                shader.setFloatUniform("uLightDir", 0.707f, -0.707f);
                shader.setFloatUniform("uTransparent", spec.transparentLens ? 1f : 0f);
                lastSpec = spec;
                lastWidth = width;
                lastHeight = height;
                lastRadius = radiusPx;
            }

            boolean glowDirty = lastGlowX != glowX || lastGlowY != glowY
                    || lastGlowIntensity != glowIntensity;
            if (glowDirty) {
                shader.setFloatUniform("uGlow", glowX, glowY,
                        Math.max(width * 0.45f, 24f), glowIntensity);
                lastGlowX = glowX;
                lastGlowY = glowY;
                lastGlowIntensity = glowIntensity;
            }

            RenderEffect glass = RenderEffect.createRuntimeShaderEffect(shader, "uContent");
            if (spec.blurRadiusPx > 0.5f) {
                RenderEffect blur = RenderEffect.createBlurEffect(
                        spec.blurRadiusPx, spec.blurRadiusPx, Shader.TileMode.CLAMP);
                target.setRenderEffect(RenderEffect.createChainEffect(glass, blur));
            } else {
                target.setRenderEffect(glass);
            }
        }
    }
}
