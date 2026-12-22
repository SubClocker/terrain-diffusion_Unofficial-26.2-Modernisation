#version 330 compatibility

#define TD_NO_CLOUD_DRAWING
#define TD_NO_CLOUD_SHADOW
#include "/include/td/td_weather.glsl"

uniform sampler2D colortex0;
uniform vec3 sunPosition;
uniform vec3 upPosition;

in vec2 texcoord;

layout(location = 0) out vec4 color;

void main() {
    vec3 rgb = texture(colortex0, texcoord).rgb;
    // the colour that follows the temperature (nothing in mild air), on linear light
    if (uTempGrade.y > 0.0) {
        float daylight = smoothstep(-0.1, 0.15, dot(normalize(sunPosition), normalize(upPosition)));
        vec3 lin = pow(max(rgb, 0.0), vec3(2.2));
        lin = td_temperature_grade(lin, vec3(0.2126, 0.7152, 0.0722), daylight);
        rgb = pow(clamp(lin, 0.0, 1.0), vec3(1.0 / 2.2));
        // a little dither against banding in the 8-bit round trip
        float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
        rgb += (n - 0.5) / 255.0;
    }
    color = vec4(rgb, 1.0);
}
