package com.eza.spicyex.ambient;

import java.util.regex.Pattern;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TexturedGradientShaderTest {
    private static final AmbientShaderEffect[] ALL = {
            AmbientShaderEffect.RIBBED_GLASS,
            AmbientShaderEffect.SILK
    };

    /** SkSL ES2 has no int overload for min()/max(); guard against reintroducing int calls. */
    private static final Pattern INT_MIN_MAX = Pattern.compile("\\b(?:min|max)\\s*\\([^)]*\\b(?:count|i0|i)\\b");

    @Test
    public void curatedTexturedPresetsDeclareAdaptive2DAndGradeContract() {
        assertNull(TexturedGradientShader.source(AmbientShaderEffect.KAWARP));
        assertNull(TexturedGradientShader.source(AmbientShaderEffect.MESH_GRADIENT));
        for (AmbientShaderEffect effect : ALL) {
            assertTrue(effect.isTexturedGradient());
            String src = TexturedGradientShader.source(effect);
            assertNotNull(effect.name(), src);
            assertTrue(effect.name(), src.contains("uniform float2 resolution;"));
            assertTrue(effect.name(), src.contains("uniform float time;"));
            assertTrue(effect.name(), src.contains("uniform float dark;"));
            assertTrue(effect.name(), src.contains("uniform float brightness;"));
            assertTrue(effect.name(), src.contains("uniform float4 u_colors[10];"));
            assertTrue(effect.name(), src.contains("uniform float u_colorsCount;"));
            assertTrue(effect.name(), src.contains("uniform float u_phase;"));
            assertTrue(effect.name(), src.contains("uniform float u_motion;"));
            assertTrue(effect.name(), src.contains("tg_oklabField2D"));
            assertTrue(effect.name(), src.contains("half4 main(float2 fragCoord)"));
            assertFalse(effect.name(), src.contains("u_lab"));
            assertFalse(effect.name() + " must not call SkSL-invalid min/max(int, int)",
                    INT_MIN_MAX.matcher(src).find());
            assertTrue(effect.name(), src.contains("mix(normal, dim, dark) * brightness"));
        }
    }

    @Test
    public void ribbedGlassUsesFrostedBlurWithDarkVoidAndSilkUsesStandardBlur() {
        assertTrue(TexturedGradientShader.usesFrostedBlur(AmbientShaderEffect.RIBBED_GLASS));
        assertFalse(TexturedGradientShader.usesFrostedBlur(AmbientShaderEffect.SILK));
        String ribbed = TexturedGradientShader.source(AmbientShaderEffect.RIBBED_GLASS);
        assertTrue("Ribbed Glass fades to unlit dark voids at top and bottom",
                ribbed.contains("poolMask") && ribbed.contains("darkVoid"));
    }
}
