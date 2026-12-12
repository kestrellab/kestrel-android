// Screen effects: the pixel grid of a handheld's screen, or the scanlines, mask and curve of a tube television. Each is
// one pass from the game's picture to the screen, at the screen's own resolution.
//
// These come from the libretro shader collections (https://github.com/libretro/slang-shaders), by way of their Metal
// versions in Texel by hernan0078 (https://github.com/hernan0078/Texel, GPL-3.0). Each author's notice is kept below; the
// GPL-2.0-or-later ones are used here under version 3. Texel's changes are kept: the LCD's lines fade out where a pixel
// covers too few of the screen's, pictures of 480 lines use half the grid, and the CRT's bloom reads only the taps that
// carry light. Changed for Kestrel Lab on Android: OpenGL ES, and light squared in the shader instead of by the texture.
#pragma once

namespace effects {

constexpr const char *common = R"(#version 300 es
precision highp float;
uniform sampler2D picture;
uniform vec2 grid;        // the console's pixels, across and down
uniform vec2 outputSize;  // the picture's size in screen pixels
uniform bool swapped;     // blue first
uniform bool unlit;       // a Game Boy's screen
uniform bool flipped;     // the lowest line first
uniform vec2 part;        // how much of the texture the picture fills
in vec2 at;
out vec4 result;

vec3 read(vec2 uv) {
    if (flipped) uv.y = 1.0 - uv.y;
    vec3 c = texture(picture, uv * part).rgb;
    return swapped ? c.bgr : c;
}
vec3 gridTexel(vec2 cell) { return read((clamp(cell, vec2(0.0), grid - 1.0) + 0.5) / grid); }
vec3 gridSample(vec2 position) { return read(clamp(position, vec2(0.5), grid - 0.5) / grid); }
)";

// zfast_lcd_standard - A very simple LCD shader meant to be used at 1080p on the raspberry pi 3.
// Copyright (C) 2017 Greg Hogan (SoltanGris42)
// This program is free software; you can redistribute it and/or modify it under the terms of the GNU General Public
// License as published by the Free Software Foundation; either version 2 of the License, or (at your option) any later
// version.
constexpr const char *lcd = R"(
void main() {
    vec2 position = at * grid;
    vec2 cell = floor(position);
    vec2 off = abs(position - cell - 0.5);
    float y = max(off.x, off.y);
    y = y * y;
    float yy = y * y;
    float yyy = yy * y;
    float scale = min(outputSize.x / grid.x, outputSize.y / grid.y);
    float border = 18.0 * smoothstep(2.0, 4.0, scale);
    vec3 colour = gridTexel(cell) * (1.0 - border * (yy - 2.7 * yyy));
    if (unlit) colour *= 0.6 + 0.4 * colour;
    result = vec4(colour, 1.0);
}
)";

// zfast_crt_standard - A simple, fast CRT shader.
// Copyright (C) 2017 Greg Hogan (SoltanGris42)
// This program is free software; you can redistribute it and/or modify it under the terms of the GNU General Public
// License as published by the Free Software Foundation; either version 2 of the License, or (at your option) any later
// version.
// Notes: This shader does scaling with a weighted linear filter for adjustable sharpness on the x and y axes based on the
// algorithm by Inigo Quilez here: http://www.iquilezles.org/www/articles/texture/texture.htm but modified to be somewhat
// sharper. Then a scanline effect that varies based on pixel brightness is applied along with a monochrome aperture mask.
constexpr const char *scanlines = R"(
void main() {
    vec2 p = at * grid;
    vec2 i = floor(p) + 0.5;
    vec2 f = p - i;
    p = i + 4.0 * f * f * f;
    p.x = mix(p.x, at.x * grid.x, 0.30);
    float y = f.y * f.y;
    float yy = y * y;
    float mask = 1.0 - (fract(floor(gl_FragCoord.x) * -0.4999) < 0.5 ? 0.25 : 0.0);
    vec3 colour = gridSample(p);
    float dark = 1.25 - 6.0 * (y - 2.05 * yy);
    float bright = 1.0 - 8.0 * (yy - 2.8 * yy * y);
    result = vec4(colour * mix(dark * mask, bright, dot(colour, vec3(0.3333 * 0.8))), 1.0);
}
)";

// PUBLIC DOMAIN CRT STYLED SCAN-LINE SHADER, by Timothy Lottes
// This is more along the style of a really good CGA arcade monitor. With RGB inputs instead of NTSC. The shadow mask
// example has the mask rotated 90 degrees for less chromatic aberration. Left it unoptimized to show the theory behind the
// algorithm. It is an example what I personally would want as a display option for pixel art games. Please take and use,
// change, or whatever.
constexpr const char *crt = R"(
float gaus(float position, float scale) { return exp2(scale * position * position); }

vec3 scanlinesAndBloom(vec2 position) {
    vec2 base = floor(position);
    vec2 away = 0.5 - (position - base);
    float pixWeight[5];
    float bloomWeight[5];
    for (int tap = 0; tap < 5; tap++) {
        pixWeight[tap] = gaus(away.x + float(tap - 2), -3.0);
        bloomWeight[tap] = gaus(away.x + float(tap - 2), -1.5);
    }
    vec3 lines = vec3(0.0);
    vec3 bloom = vec3(0.0);
    for (int line = -1; line <= 1; line++) {
        int reach = line == 0 ? 2 : 1;
        vec3 pixSum = vec3(0.0);
        vec3 bloomSum = vec3(0.0);
        float pixWeights = 0.0;
        float bloomWeights = 0.0;
        for (int tap = -2; tap <= 2; tap++) {
            vec3 texel = gridTexel(base + vec2(float(tap), float(line)));
            texel *= texel; // to light
            bloomSum += texel * bloomWeight[tap + 2];
            bloomWeights += bloomWeight[tap + 2];
            if (abs(tap) <= reach) {
                pixSum += texel * pixWeight[tap + 2];
                pixWeights += pixWeight[tap + 2];
            }
        }
        lines += pixSum / pixWeights * gaus(away.y + float(line), -8.0);
        bloom += bloomSum / bloomWeights * gaus(away.y + float(line), -2.0);
    }
    return lines + bloom * 0.15;
}

void main() {
    vec2 uv = at * 2.0 - 1.0;
    uv *= vec2(1.0 + uv.y * uv.y * 0.031, 1.0 + uv.x * uv.x * 0.041);
    uv = uv * 0.5 + 0.5;
    // Black beyond the curved edge, with a fade of one pixel.
    vec2 inside = min(uv, 1.0 - uv) * outputSize;
    float visible = clamp(min(inside.x, inside.y) + 0.5, 0.0, 1.0);
    vec3 colour = scanlinesAndBloom(uv * grid);
    vec3 mask = vec3(0.5);
    float x = fract((gl_FragCoord.x + gl_FragCoord.y * 3.0) * 0.166666666);
    if (x < 0.333) mask.r = 1.5;
    else if (x < 0.666) mask.g = 1.5;
    else mask.b = 1.5;
    colour *= 1.25 * mask * visible;
    result = vec4(sqrt(clamp(colour, 0.0, 1.0)), 1.0);
}
)";

} // namespace effects
