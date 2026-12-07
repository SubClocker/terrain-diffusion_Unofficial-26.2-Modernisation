#version 330 compatibility

#include "/include/td/td_weather.glsl"

uniform sampler2D colortex0;

in vec2 texcoord;

layout(location = 0) out vec4 color;

void main() {
    vec3 rgb = texture(colortex0, texcoord).rgb;
    // the colour that follows the temperature (nothing in mild air), on linear light
    if (uTempGrade.y > 0.0) {
        vec3 lin = pow(max(rgb, 0.0), vec3(2.2));
        lin = td_temperature_grade(lin, vec3(0.2126, 0.7152, 0.0722));
        rgb = pow(clamp(lin, 0.0, 1.0), vec3(1.0 / 2.2));
    }
    color = vec4(rgb, 1.0);
}
