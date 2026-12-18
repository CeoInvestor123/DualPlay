#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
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
// GLES port of ffx_fsr1.h EASU. External textures require individual taps.
precision highp float;
uniform highp samplerExternalOES src;
uniform mat4 transform;
uniform vec2 inputSize, outputSize;
out vec4 color;

void edge(inout vec2 dir, inout float len, float w, float a,float b,float c,float d,float e) {
    vec2 delta = vec2(d-b,e-a);
    vec2 span = max(abs(vec2(d,e)-c),abs(c-vec2(b,a)));
    vec2 ramp = min(abs(delta)/max(span,vec2(1e-6)),vec2(1));
    dir += w*delta;
    len += w*dot(ramp,ramp);
}

void main() {
    const vec2 offsets[12] = vec2[12](
        vec2(0,-1),vec2(1,-1),
        vec2(-1,0),vec2(0,0),vec2(1,0),vec2(2,0),
        vec2(-1,1),vec2(0,1),vec2(1,1),vec2(2,1),
        vec2(0,2),vec2(1,2));
    vec2 pos = gl_FragCoord.xy*inputSize/outputSize-0.5;
    vec2 f = fract(pos);
    vec3 rgb[12];
    float y[12];
    for(int i=0;i<12;i++) {
        vec2 uv = (clamp(floor(pos)+offsets[i],vec2(0),inputSize-1.0)+0.5)/inputSize;
        rgb[i]=texture(src,(transform*vec4(uv,0,1)).xy).rgb;
        y[i]=dot(rgb[i],vec3(0.5,1,0.5));
    }
    vec2 dir=vec2(0);
    float len=0.0;
    edge(dir,len,(1.0-f.x)*(1.0-f.y),y[0],y[2],y[3],y[4],y[7]);
    edge(dir,len,f.x*(1.0-f.y),y[1],y[3],y[4],y[5],y[8]);
    edge(dir,len,(1.0-f.x)*f.y,y[3],y[6],y[7],y[8],y[10]);
    edge(dir,len,f.x*f.y,y[4],y[7],y[8],y[9],y[11]);
    dir=dot(dir,dir)<1.0/32768.0 ? vec2(1,0) : normalize(dir);
    len*=0.25*len;
    vec2 scale=mix(vec2(1),vec2(1.0/max(abs(dir.x),abs(dir.y)),0.5),len);
    float lob=mix(0.5,0.21,len);
    vec3 sum=vec3(0);
    float weight=0.0;
    for(int i=0;i<12;i++) {
        vec2 v=offsets[i]-f;
        vec2 q=vec2(dot(v,dir),dot(v,vec2(-dir.y,dir.x)))*scale;
        float r=min(dot(q,q),1.0/lob);
        float a=lob*r-1.0, b=0.4*r-1.0;
        float w=a*a*(1.5625*b*b-0.5625);
        sum+=rgb[i]*w;
        weight+=w;
    }
    vec3 lo=min(min(rgb[3],rgb[4]),min(rgb[7],rgb[8]));
    vec3 hi=max(max(rgb[3],rgb[4]),max(rgb[7],rgb[8]));
    color=vec4(clamp(sum/max(weight,1e-6),lo,hi),1);
}
