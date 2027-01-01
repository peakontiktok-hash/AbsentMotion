#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <functional>

namespace cutout {

struct Letterbox {
    int left, top, width, height;
};

Letterbox letterbox(int width, int height, int size);

void unpremultiply(uint8_t *rgba, size_t stride, int width, int height);

bool netInput(const uint8_t *rgba, size_t stride, int width, int height, int size, const Letterbox &box, float *planes);

using Pass = std::function<int(const uint8_t *rgba, size_t stride, int width, int height, bool mirrored, float *alpha)>;

void mirror(float *plane, int size);

void clean(float *alpha, int w, int h);

int refine(uint8_t *rgba, size_t stride, int width, int height, const float *alpha, int w, int h, const std::atomic<bool> &cancel, const uint8_t *full = nullptr);

int closeUp(const uint8_t *rgba, size_t stride, int width, int height, int size, float *alpha, int w, int h, uint8_t *full, const Pass &pass, const std::atomic<bool> &cancel);

}
