#version 330

#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>

layout(location = 0) in vec2 vUv;
layout(location = 1) in vec4 vColor;

layout(location = 0) out vec4 fragColor;

// 不用贴图，光点的形状在片元里算。
//
// 这是「贴图的工作交给渲染」的直接结果：一张 64x64 的 alpha 图被放大到几十像素，
// 中间几档 alpha 会被双线性插值糊成台阶；而这里每个片元都是连续函数，放大多少倍都干净。
//
// 剖面 = 亮核 + 长尾，两段幂函数叠加：
//   core  在中心 1，r=0.5 处约 0.125，负责"灯芯"那一点点最亮的地方
//   halo  在中心 0.35，r=0.5 处约 0.13，负责"周围被照亮"的那圈
// 两者相加后中心明显高于边缘，但边缘不会突然断掉 —— 断掉就会显出一个圈的边。
float profile(float r) {
    float t = max(0.0, 1.0 - r);
    float core = t * t * t;
    float halo = pow(t, 1.2) * 0.35;
    return min(1.0, core + halo);
}

void main() {
    vec2 d = vUv - vec2(0.5);
    float r = length(d) * 2.0;
    if (r >= 1.0) {
        discard;
    }
    float a = profile(r) * vColor.a;
    // 加法混合：写出去的就是"加多少光"。颜色已经在顶点里按亮度归一过。
    fragColor = vec4(vColor.rgb * a, a);
}
