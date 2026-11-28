package com.eza.spicyex.lyrics.reading;

import com.eza.spicyex.lyrics.reading.ReadingModels.CanonicalLine;
import com.eza.spicyex.lyrics.reading.ReadingModels.ParsedLine;

public final class DefaultCanonicalLineBuilder {
    private final ProviderBoundaryResolver resolver = new ProviderBoundaryResolver();

    public CanonicalLine build(ParsedLine line) {
        return resolver.resolve(line).canonical;
    }
}
