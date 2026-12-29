#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
// Same-size blit used when RCAS runs without an EASU upscale.
precision highp float;
uniform highp samplerExternalOES src;
uniform mat4 transform;
uniform vec2 inputSize;
out vec4 color;
void main() {
    vec2 uv = gl_FragCoord.xy / inputSize;
    color = texture(src, (transform * vec4(uv, 0.0, 1.0)).xy);
}
