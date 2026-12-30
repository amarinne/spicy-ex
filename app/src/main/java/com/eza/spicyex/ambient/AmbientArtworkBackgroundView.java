package com.eza.spicyex.ambient;

import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.os.PowerManager;
import android.view.Choreographer;
import android.view.View;
import androidx.annotation.RequiresApi;

import com.eza.spicyex.xposed.platform.XpLog;

/** A high-precision Kawase texture animated with the desktop Kawarp equations. All renderer state is UI-thread. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
public final class AmbientArtworkBackgroundView extends View implements AmbientBackgroundLayer {
    private static final String TAG = "[SpotifyPlusAmbientView]";
    // Domain warp and output math ported from @kawarp/core. Keep float intermediates:
    // floating-point blur textures preserve smooth gradients without moving contours.
    private static final String AGSL =
            "uniform shader image;\n"
            + "uniform float2 resolution;\n"
            + "uniform float time;\n"
            + "uniform float dark;\n"
            + "uniform float brightness;\n"
            + "  float3 mod289(float3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }\n"
            + "  float2 mod289(float2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }\n"
            + "  float3 permute(float3 x) { return mod289(((x*34.0)+1.0)*x); }\n"
            + "\n"
            + "  float snoise(float2 v) {\n"
            + "    const float4 C = float4(0.211324865405187, 0.366025403784439,\n"
            + "                        -0.577350269189626, 0.024390243902439);\n"
            + "    float2 i  = floor(v + dot(v, C.yy));\n"
            + "    float2 x0 = v - i + dot(i, C.xx);\n"
            + "    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);\n"
            + "    float4 x12 = x0.xyxy + C.xxzz;\n"
            + "    x12.xy -= i1;\n"
            + "    i = mod289(i);\n"
            + "    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));\n"
            + "    float3 m = max(0.5 - float3(dot(x0,x0), dot(x12.xy,x12.xy), dot(x12.zw,x12.zw)), 0.0);\n"
            + "    m = m*m; m = m*m;\n"
            + "    float3 x = 2.0 * fract(p * C.www) - 1.0;\n"
            + "    float3 h = abs(x) - 0.5;\n"
            + "    float3 ox = floor(x + 0.5);\n"
            + "    float3 a0 = x - ox;\n"
            + "    m *= 1.79284291400159 - 0.85373472095314 * (a0*a0 + h*h);\n"
            + "    float3 g;\n"
            + "    g.x = a0.x * x0.x + h.x * x0.y;\n"
            + "    g.yz = a0.yz * x12.xz + h.yz * x12.yw;\n"
            + "    return 130.0 * dot(m, g);\n"
            + "  }\n"
            + "\n"
            + "float hash(float3 p) {\n"
            + "    p = fract(p * 0.1031);\n"
            + "    p += dot(p, p.zyx + 31.32);\n"
            + "    return fract((p.x + p.y) * p.z);\n"
            + "}\n"
            + "half4 main(float2 p) {\n"
            + "\n"
            + "    float2 uv = p / resolution;\n"
            + "    // Cover-fit the square 128px atlas tile and run noise in isotropic coordinates\n"
            + "    // so tall or wide screens do not stretch the cover or warp shapes along one axis.\n"
            + "    float2 cover = float2(min(1.0, resolution.x / resolution.y), min(1.0, resolution.y / resolution.x));\n"
            + "    float2 auv = (uv - 0.5) * cover + 0.5;\n"
            + "    float2 nuv = uv * (resolution / max(resolution.x, resolution.y));\n"
            + "    float t = time * 0.05;\n"
            + "\n"
            + "    float2 center = uv - 0.5;\n"
            + "    float centerWeight = 1.0 - smoothstep(0.0, 0.7, length(center));\n"
            + "\n"
            + "    // Large-scale movement (slow, big blobs)\n"
            + "    float n1 = snoise(nuv * 0.35 + float2(t, t * 0.7));\n"
            + "    float n2 = snoise(nuv * 0.35 + float2(-t * 0.8, t * 0.5) + float2(50.0, 50.0));\n"
            + "\n"
            + "    // Medium-scale detail (adds organic movement)\n"
            + "    float n3 = snoise(nuv * 0.9 + float2(t * 1.2, -t) + float2(100.0, 0.0));\n"
            + "    float n4 = snoise(nuv * 0.9 + float2(-t, t * 1.1) + float2(0.0, 100.0));\n"
            + "\n"
            + "    // Combine two octaves\n"
            + "    float2 warp = float2(\n"
            + "      n1 * 0.65 + n3 * 0.35,\n"
            + "      n2 * 0.65 + n4 * 0.35\n"
            + "    ) * centerWeight;\n"
            + "\n"
            + "    float2 warpedUV = auv + warp * 1.0 * cover;\n"
            + "    warpedUV = clamp(warpedUV, 0.0, 1.0);\n"
            + "\n"
            + "\n"
            + "    // Two 128px tiles retain the desktop tint-before-blur order for either dark setting.\n"
            + "    float2 samplePx = clamp(warpedUV * 128.0, 0.5, 127.5);\n"
            + "    samplePx.x += dark * 128.0;\n"
            + "    float3 c = float3(image.eval(samplePx).rgb);\n"
            + "    c *= 1.0 - dot(center, center) * 0.3;\n"
            + "    float gray = dot(c, float3(0.299, 0.587, 0.114));\n"
            + "    c = clamp(mix(float3(gray), c, mix(1.5, 0.75, dark)), 0.0, 1.0);\n"
            + "    // Desktop fullscreen CSS: normal saturate(2.5) brightness(.65), dark\n"
            + "    // brightness(.38) saturate(.9) contrast(.95). CSS saturation uses Rec.709.\n"
            + "    float cssGray = dot(c, float3(0.213, 0.715, 0.072));\n"
            + "    float3 normal = clamp(mix(float3(cssGray), c, 2.5), 0.0, 1.0) * 0.65;\n"
            + "    float3 dim = (mix(float3(cssGray), c, 0.9) * 0.38 - 0.5) * 0.95 + 0.5;\n"
            + "    c = mix(normal, dim, dark) * brightness;\n"
            + "    // Desktop hash/dither strength, moved after final darkening to retain output precision.\n"
            + "    // Zero brightness must stay exactly black.\n"
            + "    float noise = hash(float3(floor(p), 0.0));\n"
            + "    c += (noise - 0.5) * 0.008 * min(1.0, brightness * 255.0);\n"
            + "    return half4(clamp(c, 0.0, 1.0), 1.0);\n"
            + "}\n";

    private RuntimeShader shader;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fallback = new Paint(Paint.DITHER_FLAG);
    /** Kawarp's two-tile processed atlas. */
    private Bitmap texture;
    /** Original, aspect-preserving cover used only by image-backed Paper effects. */
    private Bitmap originalTexture;
    /** Shared 128x128 noise sampler for the noise-backed Paper effects, loaded lazily. */
    private volatile Bitmap noiseTexture;
    private final Object stateLock = new Object();
    private final Object noiseLock = new Object();
    private PaperShaderCatalog.Spec paperSpec;
    private final float displayDensity;
    private volatile int viewWidth;
    private boolean enabled = true, moving = true, playing = true, posted;
    private boolean forceDark;
    private long lastFrame;
    private double elapsedSeconds;
    private int colorA = Color.rgb(30,21,18), colorB = Color.rgb(16,15,16);
    private int[] paletteColors = {colorA, colorB};
    private final MeshGradientTransition meshTransition;
    private final AmbientCrossfade crossfade = new AmbientCrossfade();
    private final CrossfadeCoordinator crossfadeState = new CrossfadeCoordinator();
    private boolean adaptiveSpeed = true;
    private AmbientShaderEffect effect = AmbientShaderEffect.DEFAULT;
    /** Content-free record of the last candidate the platform refused; empty after a success. */
    private String rejectedEffect = "";
    private int lowWidth = 1, lowHeight = 1;
    private int outgoingWidth = 1, outgoingHeight = 1;
    private final Choreographer.FrameCallback frame = this::tick;
    /**
     * The AGSL noise shader's cost is per output pixel, so it's rendered into a much smaller
     * offscreen surface and upscaled (the blur/warp look hides the extra softness) instead of at
     * full view resolution every frame - a full-res fragment shader running continuously for the
     * whole lyrics session is a real sustained-heat source on older/weaker GPUs.
     */
    private static final float DEFAULT_RENDER_SCALE = 0.34f;
    /** Shorter crossfade when switching presets in the picker so selection feedback feels immediate. */
    private static final long EFFECT_SWITCH_CROSSFADE_MS = 250L;
    /** User-configurable via {@link #setRenderScale}, backing the Background panel's Quality
     *  slider - lower trades softness for less sustained GPU/heat load, higher for crisper noise. */
    private float renderScale = DEFAULT_RENDER_SCALE;
    // A RenderNode is drawn on RenderThread/GPU like the main canvas, unlike a Bitmap-backed
    // Canvas (always CPU raster) which RuntimeShader/AGSL cannot draw into at all.
    private RenderNode offscreenNode;
    private RenderNode outgoingNode;
    private RuntimeShader outgoingShader;
    private Paint outgoingPaint;
    private Bitmap outgoingTexture;
    /** Freezes the animation (last frame stays visible) once the OS reports the device running
     *  hot, instead of continuing to add GPU load on top of whatever caused it. */
    private boolean thermalThrottled;
    private PowerManager.OnThermalStatusChangedListener thermalListener;
    private float baseBrightness = 1f;

    public AmbientArtworkBackgroundView(Context context, boolean dark) {
        super(context);
        displayDensity = context.getResources().getDisplayMetrics().density;
        meshTransition = new MeshGradientTransition(MeshGradientShader.packColors(paletteColors),
                paletteColors.length, 0f, MeshGradientMotionProfile.NEUTRAL_SPEED, 0L);
        shader = buildShader(effect);
        paint.setShader(shader);
        updateFallback();
        setForceDark(dark);
    }

    /** Consistent, immutable view of renderer fields for off-UI-thread {@link #snapshot}. */
    static final class SnapshotState {
        final AmbientShaderEffect effect;
        final PaperShaderCatalog.Spec paperSpec;
        final Bitmap source;
        final int[] paletteColors;
        final double elapsedSeconds;
        final float baseBrightness;
        final boolean adaptiveSpeed;
        final float renderScale;
        final int viewWidth;
        final float density;
        final MeshGradientTransition.Sample meshSample;

        SnapshotState(AmbientShaderEffect effect, PaperShaderCatalog.Spec paperSpec, Bitmap source,
                      int[] paletteColors, double elapsedSeconds, float baseBrightness,
                      boolean adaptiveSpeed, float renderScale, int viewWidth, float density,
                      MeshGradientTransition.Sample meshSample) {
            this.effect = effect;
            this.paperSpec = paperSpec;
            this.source = source;
            this.paletteColors = paletteColors;
            this.elapsedSeconds = elapsedSeconds;
            this.baseBrightness = baseBrightness;
            this.adaptiveSpeed = adaptiveSpeed;
            this.renderScale = renderScale;
            this.viewWidth = viewWidth;
            this.density = density;
            this.meshSample = meshSample;
        }

        boolean isPaper() {
            return AmbientArtworkBackgroundView.isPaper(effect);
        }

        boolean isPaperImage() {
            return isPaper() && paperSpec != null && paperSpec.usesImageTexture;
        }

        boolean canRender() {
            if (effect == null) return false;
            if (isPaper() && paperSpec == null) return false;
            if (effect.requiresArtworkTexture() && (source == null || source.isRecycled())) {
                return false;
            }
            if (isPaperImage() && (source == null || source.isRecycled())) {
                return false;
            }
            return true;
        }

        float pixelRatio(int width) {
            if (viewWidth > 0) return density * width / viewWidth;
            return density * renderScale;
        }
    }

    /**
     * Prevents same-frame follow-up mutations (for example image + palette on a track change) from
     * overwriting an unrendered outgoing crossfade snapshot or recompiling an already separate
     * incoming shader.
     */
    static final class CrossfadeCoordinator {
        private boolean frameDrawn;

        boolean shouldCaptureOutgoing(boolean crossfadeActive, boolean shaderSharedWithOutgoing) {
            return !crossfadeActive || frameDrawn || shaderSharedWithOutgoing;
        }

        boolean shouldRebuildShader(boolean crossfadeActive, boolean shaderSharedWithOutgoing) {
            return crossfadeActive && shaderSharedWithOutgoing;
        }

        void onCaptured() {
            frameDrawn = false;
        }

        void onCrossfadeFrameDrawn() {
            frameDrawn = true;
        }

        void onCleared() {
            frameDrawn = false;
        }
    }

    /** The AGSL text for one selection; kept package-visible so the source contract is testable. */
    static String shaderSource(AmbientShaderEffect selection) {
        if (selection == AmbientShaderEffect.MESH_GRADIENT) return MeshGradientShader.SOURCE;
        if (selection == null || selection == AmbientShaderEffect.KAWARP) return AGSL;
        if (TexturedGradientShader.isTexturedGradient(selection)) {
            return TexturedGradientShader.source(selection);
        }
        String source = paperSpec(selection).source;
        if (selection == AmbientShaderEffect.PULSING_BORDER) {
            // The upstream helper sizes a centered showcase object. Ambient lyrics need the
            // effect to hug the actual output surface, including portrait screens.
            source = source.replace("vec2 borderUV = ps_responsiveUV(fragCoord);",
                    "vec2 borderUV = vec2(fragCoord.x / u_resolution.x - 0.5,"
                            + " 0.5 - fragCoord.y / u_resolution.y);")
                    .replace("float canvasRatio = ps_responsiveBoxGivenSize().x / ps_responsiveBoxGivenSize().y;",
                            "float canvasRatio = u_resolution.x / max(u_resolution.y, 1.0);");
        } else if (selection == AmbientShaderEffect.GOD_RAYS) {
            // The upstream light source floats inside a centered tile. Behind lyrics the rays fall
            // from the middle of the top screen edge, measured in short-side units on any aspect.
            // Also guard pow(negative, 4.0) when u_density < 0.5, which yields NaN in SkSL/GLSL
            // and blanks every ray (0.0 * NaN = NaN).
            source = source.replace("vec2 shapeUv = ps_objectUV(fragCoord);",
                    "vec2 shapeUv = vec2(fragCoord.x - 0.5 * u_resolution.x, -fragCoord.y)"
                            + " / max(min(u_resolution.x, u_resolution.y), 1.0);")
                    .replace("pow(4.5 * (u_density - 0.5), 4.0)",
                            "pow(max(0.0, 4.5 * (u_density - 0.5)), 4.0)");
        } else if (selection == AmbientShaderEffect.DOT_ORBIT) {
            // Upstream dots end in a one-pixel edge; behind lyrics they fade out from the center.
            source = source.replace("float edgeWidth = ps_pixelDerivative(1.0);",
                    "float edgeWidth = max(ps_pixelDerivative(1.0), 0.8 * radius);");
        } else if (selection == AmbientShaderEffect.METABALLS) {
            // Same for the blob outline: a wide threshold band lets neighbouring blobs melt.
            source = source.replace("float finalShape = smoothstep(0.4, 0.4 + edgeWidth, totalShape);",
                    "float finalShape = smoothstep(0.1, 0.75 + edgeWidth, totalShape);");
        }
        return source;
    }

    private static boolean isPaper(AmbientShaderEffect candidate) {
        return candidate != null && candidate.isPaper();
    }

    /** True for shaders driven directly by {@link #meshTransition} (u_colors/u_phase/u_motion). */
    private static boolean usesMeshTransition(AmbientShaderEffect candidate) {
        return candidate == AmbientShaderEffect.MESH_GRADIENT
                || TexturedGradientShader.isTexturedGradient(candidate);
    }

    private int surfaceWidthFor(AmbientShaderEffect candidate) {
        int w = getWidth();
        if (w <= 0) return lowWidth;
        return Math.max(1, Math.round(w * renderScale));
    }

    private int surfaceHeightFor(AmbientShaderEffect candidate) {
        int h = getHeight();
        if (h <= 0) return lowHeight;
        return Math.max(1, Math.round(h * renderScale));
    }

    private static PaperShaderCatalog.Spec paperSpec(AmbientShaderEffect candidate) {
        PaperShaderCatalog.Spec spec = PaperShaderCatalog.get(candidate.argument());
        if (spec == null) throw new IllegalArgumentException("Unknown Paper effect");
        return spec;
    }

    private RuntimeShader buildShader(AmbientShaderEffect candidate) {
        RuntimeShader next = new RuntimeShader(shaderSource(candidate));
        int targetW = surfaceWidthFor(candidate);
        int targetH = surfaceHeightFor(candidate);
        if (isPaper(candidate)) {
            PaperShaderCatalog.Spec spec = paperSpec(candidate);
            PaperShaderBinding.applyDefaultsAndPalette(next, spec, paletteColors);
            applyPaperGlobals(next, spec, targetW, targetH, livePixelRatio());
            applyPaperGrade(next, forceDark, baseBrightness);
            bindPaperInputs(next, spec);
        } else if (TexturedGradientShader.isTexturedGradient(candidate)) {
            next.setFloatUniform("resolution", targetW, targetH);
            next.setFloatUniform("time", (float) elapsedSeconds);
            applyNativeGrade(next, forceDark, baseBrightness);
            applyMeshPalette(next);
            next.setFloatUniform("u_phase", meshTransition.phase());
            next.setFloatUniform("u_motion", effectiveMotionSpeed());
        } else {
            next.setFloatUniform("resolution", targetW, targetH);
            next.setFloatUniform("time", (float) elapsedSeconds);
            applyNativeGrade(next, forceDark, baseBrightness);
            if (candidate == AmbientShaderEffect.MESH_GRADIENT) {
                applyMeshPalette(next);
                next.setFloatUniform("u_distortion", 0.8f);
                next.setFloatUniform("u_swirl", 0.1f);
                next.setFloatUniform("u_phase", meshTransition.phase());
                next.setFloatUniform("u_motion", effectiveMotionSpeed());
                // Mesh Gradient ships with grain off; the upstream guards keep the work out of the
                // default frame without deleting the sourced maths.
                next.setFloatUniform("u_grainMixer", 0f);
                next.setFloatUniform("u_grainOverlay", 0f);
            } else {
                bindTexture(next);
            }
        }
        return next;
    }

    private void applyMeshPalette(RuntimeShader target) {
        target.setFloatUniform("u_colors", meshTransition.colors());
        target.setFloatUniform("u_colorsCount", meshTransition.count());
    }

    private void applyPaperPalette(RuntimeShader target, PaperShaderCatalog.Spec spec) {
        if (spec == null) return;
        for (java.util.Map.Entry<String, float[]> entry
                : PaperShaderBinding.paletteUniforms(spec, paletteColors).entrySet()) {
            Integer capacity = spec.colorCapacities.get(entry.getKey());
            float[] values = entry.getValue();
            if (capacity != null && capacity > 1) {
                target.setFloatUniform(entry.getKey(), values);
            } else {
                target.setFloatUniform(entry.getKey(),
                        values[0], values[1], values[2], values[3]);
            }
        }
    }

    /** Applies the imported sizing defaults plus the shared resolution/time/pixel-ratio contract. */
    private void applyPaperGlobals(RuntimeShader target, PaperShaderCatalog.Spec spec,
                                   int width, int height, float pixelRatio) {
        PaperShaderBinding.applyGlobals(target, spec, width, height, pixelRatio, elapsedSeconds);
        if (!spec.usesImageTexture || !hasOriginal()) {
            target.setFloatUniform("u_imageAspectRatio", 1f);
        }
    }

    private static void applyNativeGrade(RuntimeShader target, boolean dark, float brightness) {
        target.setFloatUniform("dark", dark ? 1f : 0f);
        target.setFloatUniform("brightness", brightness);
    }

    private static void applyPaperGrade(RuntimeShader target, boolean dark, float brightness) {
        target.setFloatUniform("ambient_dark", dark ? 1f : 0f);
        target.setFloatUniform("ambient_brightness", brightness);
    }

    /**
     * Switches the shader behind the same layer, scale, cadence and grade. A candidate the platform
     * refuses leaves the previous shader running: the failure is logged content-free and reported
     * once, and there is no automatic retry.
     */
    @Override
    public boolean setEffect(AmbientShaderEffect next) {
        if (next == null) return false;
        if (next == effect) {
            rejectedEffect = "";
            return true;
        }
        RuntimeShader replacement;
        try {
            replacement = buildShader(next);
        } catch (Throwable t) {
            rejectedEffect = next.argument();
            String detail = t.getMessage();
            String safeDetail = detail == null ? "" : detail.replace('\n', ' ').trim();
            if (safeDetail.length() > 160) safeDetail = safeDetail.substring(0, 160);
            XpLog.log(TAG + " ambient effect rejected effect=" + next.argument()
                    + " error=" + t.getClass().getSimpleName()
                    + (safeDetail.isEmpty() ? "" : " detail=" + safeDetail));
            return false;
        }
        if (crossfadeState.shouldCaptureOutgoing(crossfade.active(), shaderSharedWithOutgoing())) {
            captureOutgoingForCrossfade(EFFECT_SWITCH_CROSSFADE_MS);
        }
        PaperShaderCatalog.Spec nextSpec = isPaper(next) ? paperSpec(next) : null;
        synchronized (stateLock) {
            effect = next;
            paperSpec = nextSpec;
        }
        rejectedEffect = "";
        shader = replacement;
        paint.setShader(shader);
        if (getWidth() > 0 && getHeight() > 0) {
            lowWidth = surfaceWidthFor(next);
            lowHeight = surfaceHeightFor(next);
            if (offscreenNode != null) {
                applyLayerBlur(offscreenNode, next);
                offscreenNode.setPosition(0, 0, lowWidth, lowHeight);
            }
        }
        schedule();
        invalidate();
        return true;
    }

    /** Content-free effect state for the debug CLI and evidence logs. */
    public String effectStatus() {
        return "effect=" + effect.argument()
                + " rejected=" + (rejectedEffect.isEmpty() ? "none" : rejectedEffect);
    }

    @Override
    public boolean usesArtworkTexture() {
        if (isPaper(effect)) return paperSpec != null && paperSpec.usesImageTexture;
        return effect.requiresArtworkTexture();
    }

    @Override
    public boolean usesOriginalArtwork() {
        return isPaper(effect) && paperSpec != null && paperSpec.usesImageTexture;
    }

    private boolean hasOriginal() {
        return originalTexture != null && !originalTexture.isRecycled();
    }

    private void bindTexture(RuntimeShader target) {
        Bitmap source = texture;
        if (source == null || source.isRecycled()) return;
        target.setInputShader("image", PaperShaderBinding.linearTexture(source));
    }

    private void bindPaperInputs(RuntimeShader target, PaperShaderCatalog.Spec spec) {
        if (spec.usesNoiseTexture) {
            PaperShaderBinding.bindNoise(target, ensureNoise());
        }
        Bitmap original = originalTexture;
        if (spec.usesImageTexture && original != null && !original.isRecycled()) {
            PaperShaderBinding.bindArtwork(target, original);
        }
    }

    private Bitmap ensureNoise() {
        Bitmap noise = noiseTexture;
        if (noise != null && !noise.isRecycled()) return noise;
        synchronized (noiseLock) {
            noise = noiseTexture;
            if (noise == null || noise.isRecycled()) {
                noise = PaperShaderBinding.loadNoise();
                noiseTexture = noise;
            }
            return noise;
        }
    }

    private boolean renderable() {
        if (isPaper(effect)) {
            return paperSpec != null
                    && (!paperSpec.usesImageTexture || hasOriginal());
        }
        return !effect.requiresArtworkTexture() || (texture != null && !texture.isRecycled());
    }

    private boolean effectAnimates() {
        if (isPaper(effect)) {
            return paperSpec != null && paperSpec.animated && paperSpec.speed != 0f;
        }
        return true;
    }

    private float livePixelRatio() {
        return displayDensity * renderScale;
    }

    private void applyGrade() {
        if (shader == null) return;
        if (isPaper(effect)) applyPaperGrade(shader, forceDark, baseBrightness);
        else applyNativeGrade(shader, forceDark, baseBrightness);
    }

    public View asView() { return this; }
    public void setForceDark(boolean dark) {
        forceDark = dark;
        applyGrade();
        invalidate();
    }
    public void setDarkening(float brightness, ColorFilter filter) {
        synchronized (stateLock) {
            baseBrightness = brightness;
        }
        applyGrade();
        // Animated shader receives brightness directly; only the fallback canvas needs a filter.
        fallback.setColorFilter(filter);
        invalidate();
    }

    /** Enables or disables lyric-density speed modulation across every animated shader preset. */
    public void setAdaptiveSpeed(boolean value) {
        if (adaptiveSpeed == value) return;
        synchronized (stateLock) {
            adaptiveSpeed = value;
        }
        if (usesMeshTransition(effect) && shader != null) {
            shader.setFloatUniform("u_motion", effectiveMotionSpeed());
            invalidate();
        }
    }

    /** Pure speed multiplier for tests and shader uniform/clock updates. */
    static float effectiveMotionSpeed(boolean adaptive, float profileSpeed) {
        if (!adaptive) return MeshGradientMotionProfile.NEUTRAL_SPEED;
        return Math.max(MeshGradientMotionProfile.MIN_SPEED,
                Math.min(MeshGradientMotionProfile.MAX_SPEED, profileSpeed));
    }

    private float effectiveMotionSpeed() {
        return effectiveMotionSpeed(adaptiveSpeed, meshTransition.speed());
    }

    /** Starts one palette/profile handoff; callers provide a monotonically increasing track generation. */
    public boolean setMeshPaletteAndMotion(int[] colors, float phase, float speed, long generation) {
        if (colors == null || colors.length < 2 || generation < meshTransition.generation()) return false;
        boolean paletteChanged = !java.util.Arrays.equals(paletteColors, colors);
        float[] packed = MeshGradientShader.packColors(colors);
        boolean accepted = meshTransition.begin(generation, System.nanoTime(), phase, speed,
                packed, colors.length);
        if (accepted) {
            if (isPaper(effect)
                    && paletteChanged && renderable()
                    && crossfadeState.shouldCaptureOutgoing(crossfade.active(), shaderSharedWithOutgoing())) {
                captureOutgoingForCrossfade();
            }
            int[] clonedPalette = colors.clone();
            synchronized (stateLock) {
                paletteColors = clonedPalette;
            }
            colorA = colors[0]; colorB = colors[colors.length - 1];
            updateFallback();
            invalidate();
        }
        if (accepted && usesMeshTransition(effect)) {
            if (motionRunning()) meshTransition.advance(System.nanoTime());
            else meshTransition.finish();
            applyMeshPalette(shader);
            shader.setFloatUniform("u_phase", meshTransition.phase());
            shader.setFloatUniform("u_motion", effectiveMotionSpeed());
            schedule();
        }
        if (accepted && isPaper(effect)) {
            if (paletteChanged
                    && crossfadeState.shouldRebuildShader(crossfade.active(), shaderSharedWithOutgoing())) {
                // Rebuild a fresh incoming shader so the outgoing snapshot keeps the previous palette.
                try {
                    shader = buildShader(effect);
                    paint.setShader(shader);
                } catch (Throwable ignored) {
                    applyPaperPalette(shader, paperSpec);
                }
            } else {
                applyPaperPalette(shader, paperSpec);
            }
            schedule();
        }
        return accepted;
    }

    public void setPlaying(boolean value) {
        if (playing == value) return;
        playing = value; schedule();
    }
    public void setMotionEnabled(boolean value) {
        if (moving == value) return;
        moving = value;
        if (!moving) {
            synchronized (stateLock) {
                elapsedSeconds = 0;
            }
        }
        schedule(); invalidate();
    }
    public void pauseRendering() { enabled = false; schedule(); }
    public void resumeRendering() { enabled = true; schedule(); }

    /** Accepts a prepared, module-owned texture. No asynchronous upload can outlive this call. */
    public void updateImage(Bitmap prepared) {
        updateImage(prepared, null);
    }

    /**
     * Accepts the prepared normal/dark texture atlas. The profile is retained in the shared
     * handoff contract, but desktop Kawarp does not modulate brightness by artwork variance.
     * Mesh Gradient is palette-only, so the texture is retained for a later switch back but not
     * bound to the running shader.
     */
    public void updateImage(Bitmap prepared, AmbientArtworkProfile profile) {
        if (prepared == null || prepared.isRecycled()) return;
        boolean swap = effect == AmbientShaderEffect.KAWARP && texture != null && texture != prepared;
        if (swap && crossfadeState.shouldCaptureOutgoing(crossfade.active(), shaderSharedWithOutgoing())) {
            captureOutgoingForCrossfade();
        }
        synchronized (stateLock) {
            texture = prepared;
            // The atlas and the Paper original are different representations; never sample one as
            // the other after an effect change.
            originalTexture = null;
        }
        if (effect == AmbientShaderEffect.KAWARP) {
            if (swap && crossfadeState.shouldRebuildShader(crossfade.active(), shaderSharedWithOutgoing())) {
                try {
                    shader = buildShader(effect);
                } catch (Throwable ignored) {
                    bindTexture(shader);
                }
            } else {
                bindTexture(shader);
            }
        }
        // Dropping references lets RenderThread finish using the previous texture before collection.
        paint.setShader(shader);
        schedule(); invalidate();
    }

    /** Installs the owned, aspect-preserving cover sampled by Paper image effects. */
    @Override
    public void updateOriginalImage(Bitmap art) {
        if (art == null || art.isRecycled()) return;
        boolean swap = isPaper(effect) && paperSpec != null && paperSpec.usesImageTexture
                && originalTexture != null && originalTexture != art;
        if (swap && crossfadeState.shouldCaptureOutgoing(crossfade.active(), shaderSharedWithOutgoing())) {
            captureOutgoingForCrossfade();
        }
        synchronized (stateLock) {
            originalTexture = art;
            texture = null;
        }
        if (isPaper(effect) && paperSpec != null && paperSpec.usesImageTexture) {
            if (swap && crossfadeState.shouldRebuildShader(crossfade.active(), shaderSharedWithOutgoing())) {
                try {
                    shader = buildShader(effect);
                } catch (Throwable ignored) {
                    PaperShaderBinding.bindArtwork(shader, art);
                }
            } else {
                PaperShaderBinding.bindArtwork(shader, art);
            }
        }
        paint.setShader(shader);
        schedule(); invalidate();
    }

    private SnapshotState captureSnapshotState(long nowNanos) {
        synchronized (stateLock) {
            AmbientShaderEffect currentEffect = effect;
            Bitmap source = isPaper(currentEffect) ? originalTexture : texture;
            MeshGradientTransition.Sample sample = usesMeshTransition(currentEffect)
                    ? meshTransition.sample(nowNanos)
                    : null;
            return new SnapshotState(
                    currentEffect,
                    paperSpec,
                    source,
                    paletteColors.clone(),
                    elapsedSeconds,
                    baseBrightness,
                    adaptiveSpeed,
                    renderScale,
                    viewWidth,
                    displayDensity,
                    sample
            );
        }
    }

    /**
     * One frame of this background at {@code width} x {@code height}, for the lyric share card.
     * Renders with its own copy of the shader (so the live view's uniforms are never touched from
     * another thread) through an offscreen HardwareRenderer, and softens it like the live layer.
     * Null when the selected effect needs artwork and none exists yet, or the platform refuses.
     */
    public Bitmap snapshot(int width, int height) {
        SnapshotState snap = captureSnapshotState(System.nanoTime());
        if (!snap.canRender()) return null;
        android.media.ImageReader reader = null;
        HardwareRenderer renderer = null;
        try {
            RuntimeShader copy = new RuntimeShader(shaderSource(snap.effect));
            if (snap.isPaper()) {
                PaperShaderBinding.applyDefaultsAndPalette(copy, snap.paperSpec, snap.paletteColors);
                PaperShaderBinding.applyGlobals(copy, snap.paperSpec, width, height,
                        snap.pixelRatio(width), snap.elapsedSeconds);
                applyPaperGrade(copy, false, snap.baseBrightness);
                if (!snap.paperSpec.usesImageTexture || snap.source == null) {
                    copy.setFloatUniform("u_imageAspectRatio", 1f);
                }
                if (snap.paperSpec.usesNoiseTexture) {
                    PaperShaderBinding.bindNoise(copy, ensureNoise());
                }
                if (snap.isPaperImage()) PaperShaderBinding.bindArtwork(copy, snap.source);
            } else if (TexturedGradientShader.isTexturedGradient(snap.effect)) {
                MeshGradientTransition.Sample sample = snap.meshSample;
                copy.setFloatUniform("u_colors", sample.colors);
                copy.setFloatUniform("u_colorsCount", sample.count);
                copy.setFloatUniform("u_phase", sample.phase);
                copy.setFloatUniform("u_motion", effectiveMotionSpeed(snap.adaptiveSpeed, sample.speed));
                copy.setFloatUniform("resolution", width, height);
                copy.setFloatUniform("time", (float) snap.elapsedSeconds);
                copy.setFloatUniform("dark", 0f);
                copy.setFloatUniform("brightness", snap.baseBrightness);
            } else if (snap.effect == AmbientShaderEffect.MESH_GRADIENT) {
                MeshGradientTransition.Sample sample = snap.meshSample;
                copy.setFloatUniform("u_colors", sample.colors);
                copy.setFloatUniform("u_colorsCount", sample.count);
                copy.setFloatUniform("u_distortion", 0.8f);
                copy.setFloatUniform("u_swirl", 0.1f);
                copy.setFloatUniform("u_phase", sample.phase);
                copy.setFloatUniform("u_motion", effectiveMotionSpeed(snap.adaptiveSpeed, sample.speed));
                copy.setFloatUniform("u_grainMixer", 0f);
                copy.setFloatUniform("u_grainOverlay", 0f);
                copy.setFloatUniform("resolution", width, height);
                copy.setFloatUniform("time", (float) snap.elapsedSeconds);
                copy.setFloatUniform("dark", 0f);
                copy.setFloatUniform("brightness", snap.baseBrightness);
            } else {
                BitmapShader input = new BitmapShader(snap.source, Shader.TileMode.CLAMP,
                        Shader.TileMode.CLAMP);
                input.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                copy.setInputShader("image", input);
                copy.setFloatUniform("resolution", width, height);
                copy.setFloatUniform("time", (float) snap.elapsedSeconds);
                copy.setFloatUniform("dark", 0f);
                copy.setFloatUniform("brightness", snap.baseBrightness);
            }
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setShader(copy);
            RenderNode node = new RenderNode("ambientSnapshot");
            node.setPosition(0, 0, width, height);
            if (TexturedGradientShader.usesFrostedBlur(snap.effect)) {
                float frost = Math.max(6f, 14f * Math.min(width, height) / 1080f);
                node.setRenderEffect(RenderEffect.createBlurEffect(frost, frost, Shader.TileMode.CLAMP));
            } else {
                node.setRenderEffect(RenderEffect.createBlurEffect(9f, 9f, Shader.TileMode.CLAMP));
            }
            RecordingCanvas canvas = node.beginRecording();
            canvas.drawRect(0, 0, width, height, p);
            node.endRecording();
            reader = android.media.ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1,
                    android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
                            | android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
            renderer = new HardwareRenderer();
            renderer.setSurface(reader.getSurface());
            renderer.setContentRoot(node);
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            try (android.media.Image image = reader.acquireNextImage()) {
                if (image == null) return null;
                android.hardware.HardwareBuffer buffer = image.getHardwareBuffer();
                if (buffer == null) return null;
                Bitmap wrapped = null;
                try {
                    wrapped = Bitmap.wrapHardwareBuffer(buffer,
                            ColorSpace.get(ColorSpace.Named.SRGB));
                    return wrapped == null ? null : wrapped.copy(Bitmap.Config.ARGB_8888, false);
                } finally {
                    if (wrapped != null) wrapped.recycle();
                    buffer.close();
                }
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (renderer != null) renderer.destroy();
            if (reader != null) reader.close();
        }
    }

    public void release() {
        enabled = false;
        clearCrossfade();
        schedule();
        if (usesArtworkTexture()) {
            paint.setShader(null);
            Shader blank = new LinearGradient(0,0,1,1,Color.TRANSPARENT,Color.TRANSPARENT,Shader.TileMode.CLAMP);
            if (effect == AmbientShaderEffect.KAWARP) {
                shader.setInputShader("image", blank);
            } else if (paperSpec != null) {
                shader.setInputShader("u_image", blank);
            }
        }
        synchronized (stateLock) {
            texture = null;
            originalTexture = null;
        }
        synchronized (noiseLock) {
            noiseTexture = null;
        }
        invalidate();
    }

    @SuppressWarnings("ReferenceEquality")
    private boolean shaderSharedWithOutgoing() {
        return shader != null && shader == outgoingShader;
    }

    private void captureOutgoingForCrossfade() {
        captureOutgoingForCrossfade(MeshGradientTransition.DURATION_MS);
    }

    private void captureOutgoingForCrossfade(long baseDurationMs) {
        if (!com.eza.spicyex.ui.Motion.animationsEnabled() || thermalThrottled || !renderable()
                || shader == null || offscreenNode == null || lowWidth <= 0 || lowHeight <= 0
                || !isAttachedToWindow() || getWindowVisibility() != VISIBLE || !isShown()) {
            return;
        }
        long durMs = com.eza.spicyex.ui.Motion.dur((int) baseDurationMs);
        if (durMs <= 0L) return;
        if (outgoingNode == null) {
            outgoingNode = new RenderNode("ambientOutgoing");
            outgoingNode.setUseCompositingLayer(true, null);
        }
        applyLayerBlur(outgoingNode, effect);
        outgoingWidth = lowWidth;
        outgoingHeight = lowHeight;
        outgoingNode.setPosition(0, 0, outgoingWidth, outgoingHeight);
        outgoingShader = shader;
        outgoingTexture = isPaper(effect) ? originalTexture : texture;
        if (outgoingPaint == null) outgoingPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        outgoingPaint.setShader(outgoingShader);
        RecordingCanvas recording = outgoingNode.beginRecording();
        recording.drawRect(0, 0, lowWidth, lowHeight, outgoingPaint);
        outgoingNode.endRecording();
        outgoingNode.setAlpha(1f);
        if (crossfade.begin(System.nanoTime(), durMs)) {
            crossfadeState.onCaptured();
        }
    }

    private void clearCrossfade() {
        crossfade.cancel();
        crossfadeState.onCleared();
        outgoingShader = null;
        outgoingTexture = null;
        if (outgoingPaint != null) outgoingPaint.setShader(null);
        if (outgoingNode != null) outgoingNode.discardDisplayList();
    }

    private void applyLayerBlur(RenderNode node, AmbientShaderEffect candidate) {
        if (node == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        float baseRadius = TexturedGradientShader.usesFrostedBlur(candidate) ? 4.4f : 3.2f;
        float radius = Math.max(1.5f, baseRadius * renderScale / DEFAULT_RENDER_SCALE);
        node.setRenderEffect(RenderEffect.createBlurEffect(
                radius, radius, Shader.TileMode.CLAMP));
    }

    private boolean motionRunning() {
        return enabled && moving && playing && !thermalThrottled && effectAnimates()
                && renderable() && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown()
                && com.eza.spicyex.ui.Motion.animationsEnabled();
    }

    private boolean crossfading() {
        return enabled && !thermalThrottled && crossfade.active() && renderable()
                && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown()
                && com.eza.spicyex.ui.Motion.animationsEnabled();
    }

    private boolean animating() {
        return motionRunning() || crossfading();
    }

    private void schedule() {
        if (!animating()) {
            if (crossfade.active()) {
                clearCrossfade();
                invalidate();
            }
            if (meshTransition.finish() && usesMeshTransition(effect)) {
                applyMeshPalette(shader);
                shader.setFloatUniform("u_phase", meshTransition.phase());
                shader.setFloatUniform("u_motion", effectiveMotionSpeed());
                invalidate();
            }
            Choreographer.getInstance().removeFrameCallback(frame);
            posted = false; lastFrame = 0; return;
        }
        if (!posted) {
            posted = true;
            // ~60fps during short crossfades; ~20fps for steady ambient drift to save GPU power.
            long delayMs = crossfade.active() ? 16L : 50L;
            Choreographer.getInstance().postFrameCallbackDelayed(frame, delayMs);
        }
    }
    private void tick(long now) {
        posted = false;
        if (!animating()) { lastFrame = 0; return; }
        if (motionRunning()) {
            if (lastFrame != 0) {
                double dt = Math.min(0.1, (now - lastFrame) / 1e9);
                // Mesh-transition shaders multiply time by u_motion in AGSL; scale clock delta for all other presets.
                double rate = usesMeshTransition(effect) ? 1.0 : effectiveMotionSpeed();
                synchronized (stateLock) {
                    elapsedSeconds += dt * rate;
                }
            }
            lastFrame = now;
        } else {
            lastFrame = 0;
        }
        invalidate();
        schedule();
    }
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        registerThermalListener();
        schedule();
    }
    protected void onDetachedFromWindow() {
        unregisterThermalListener();
        clearCrossfade();
        Choreographer.getInstance().removeFrameCallback(frame);
        posted = false; lastFrame = 0;
        super.onDetachedFromWindow();
    }
    private void registerThermalListener() {
        if (thermalListener != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        try {
            thermalListener = status -> {
                boolean hot = status >= PowerManager.THERMAL_STATUS_MODERATE;
                if (hot == thermalThrottled) return;
                thermalThrottled = hot;
                schedule();
            };
            pm.addThermalStatusListener(getContext().getMainExecutor(), thermalListener);
            thermalThrottled = pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE;
        } catch (Throwable ignored) {
            thermalListener = null;
        }
    }
    private void unregisterThermalListener() {
        if (thermalListener == null) return;
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            try { pm.removeThermalStatusListener(thermalListener); } catch (Throwable ignored) { }
        }
        thermalListener = null;
        thermalThrottled = false;
    }
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (frame != null) schedule();
    }
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed,visibility);
        if (frame != null) schedule();
    }
    /** Quality<->performance slider (Background panel), 0.15-1.0: lower renders the offscreen
     *  noise surface at a coarser resolution (softer, cheaper on the GPU), 1.0 is full view
     *  resolution. Re-sizes the offscreen surface immediately if already laid out. */
    public void setRenderScale(float scale) {
        float clamped = Math.max(0.15f, Math.min(1f, scale));
        if (clamped == renderScale) return;
        synchronized (stateLock) {
            renderScale = clamped;
        }
        if (getWidth() > 0 && getHeight() > 0) onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
    }

    protected void onSizeChanged(int w,int h,int oldw,int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);
        viewWidth = w;
        int lowW = Math.max(1, Math.round(w * renderScale));
        int lowH = Math.max(1, Math.round(h * renderScale));
        lowWidth = lowW;
        lowHeight = lowH;
        // Uniform tracks the offscreen surface's own size, not the view's - the shader's uv
        // mapping (p / resolution) only needs to span 0..1 across whatever it's drawn onto.
        if (isPaper(effect) && paperSpec != null) {
            PaperShaderBinding.applyGlobals(shader, paperSpec, lowW, lowH,
                    livePixelRatio(), elapsedSeconds);
        } else {
            shader.setFloatUniform("resolution", lowW, lowH);
        }
        if (offscreenNode == null) {
            offscreenNode = new RenderNode("ambientArtwork");
            // The compositing layer is what makes this node an actual lowW x lowH surface. Without
            // it, drawRenderNode just replays the rect under the parent's scale, so the shader ran
            // per full-resolution screen pixel on every frame the lyrics above it redrew. With it,
            // the shader runs only when onDraw re-records (the ~20fps tick); other frames reuse
            // the layer texture, bilinear-upscaled.
            offscreenNode.setUseCompositingLayer(true, null);
        }
        // Soften the low-resolution layer before it is upscaled. Unblurred, its warp edges and
        // dither stair-step and shimmer once magnified (the background "crawled"), while the
        // blurred lyric rows over it are smooth; a small blur at layer scale gives both the same
        // soft texture. Cheap: it runs on the small layer, and only when the layer is redrawn.
        applyLayerBlur(offscreenNode, effect);
        offscreenNode.setPosition(0, 0, lowW, lowH);
        clearCrossfade();
        if (outgoingNode != null) {
            applyLayerBlur(outgoingNode, effect);
            outgoingWidth = lowW;
            outgoingHeight = lowH;
            outgoingNode.setPosition(0, 0, lowW, lowH);
        }
        updateFallback();
    }
    private void updateFallback() {
        fallback.setShader(new LinearGradient(0,0,Math.max(1,getWidth()),Math.max(1,getHeight()),
                colorA,colorB,Shader.TileMode.CLAMP));
    }
    protected void onDraw(Canvas canvas) {
        long nowNanos = System.nanoTime();
        boolean transitionChanged = meshTransition.advance(nowNanos);
        if (usesMeshTransition(effect)) {
            shader.setFloatUniform("u_phase", meshTransition.phase());
            shader.setFloatUniform("u_motion", effectiveMotionSpeed());
            if (transitionChanged) applyMeshPalette(shader);
        }
        if (renderable()) {
            if (isPaper(effect) && paperSpec != null) {
                shader.setFloatUniform("u_time", PaperShaderBinding.paperTime(paperSpec, elapsedSeconds));
            } else {
                shader.setFloatUniform("time", (float) elapsedSeconds);
            }
            if (offscreenNode != null && canvas.isHardwareAccelerated()) {
                int lowW = offscreenNode.getWidth(), lowH = offscreenNode.getHeight();
                RecordingCanvas recording = offscreenNode.beginRecording();
                recording.drawRect(0, 0, lowW, lowH, paint);
                offscreenNode.endRecording();
                canvas.save();
                canvas.scale(getWidth() / (float) lowW, getHeight() / (float) lowH);
                canvas.drawRenderNode(offscreenNode);
                canvas.restore();
                if (crossfade.active() && outgoingNode != null && outgoingNode.hasDisplayList()) {
                    float outAlpha = crossfade.outgoingAlpha(nowNanos);
                    if (outAlpha > 0.001f) {
                        outgoingNode.setAlpha(outAlpha);
                        canvas.save();
                        canvas.scale(getWidth() / (float) Math.max(1, outgoingWidth),
                                getHeight() / (float) Math.max(1, outgoingHeight));
                        canvas.drawRenderNode(outgoingNode);
                        canvas.restore();
                        crossfadeState.onCrossfadeFrameDrawn();
                    } else {
                        clearCrossfade();
                    }
                }
                return;
            }
        }
        canvas.drawRect(0,0,getWidth(),getHeight(),renderable() ? paint : fallback);
    }
}
