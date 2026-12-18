#version 300 es
// FidelityFX Super Resolution Sample
//
// Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files(the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and / or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions :
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.
// GLES port of ffx_fsr1.h RCAS with a linear strength control.
precision highp float;
uniform highp sampler2D src;
uniform float strength;
out vec4 color;
vec3 readAt(ivec2 p) {
    return texelFetch(src,clamp(p,ivec2(0),textureSize(src,0)-1),0).rgb;
}
void main() {
    ivec2 p=ivec2(gl_FragCoord.xy);
    vec3 e=readAt(p);
    vec3 b=readAt(p+ivec2(0,-1)), d=readAt(p+ivec2(-1,0));
    vec3 f=readAt(p+ivec2(1,0)), h=readAt(p+ivec2(0,1));
    vec3 lo=min(min(b,d),min(f,h)), hi=max(max(b,d),max(f,h));
    vec3 lower=-min(lo,e)/max(4.0*hi,vec3(1e-6));
    vec3 upper=(max(hi,e)-1.0)/max(4.0*(1.0-lo),vec3(1e-6));
    vec3 bound=max(lower,upper);
    float w=clamp(max(bound.r,max(bound.g,bound.b)),-0.1875,0.0)*strength;
    color=vec4((e+w*(b+d+f+h))/(1.0+4.0*w),1);
}
