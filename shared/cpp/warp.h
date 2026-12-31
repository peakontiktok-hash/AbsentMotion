#pragma once

#include <cstdint>
#include <vector>

namespace am::warp {

struct Pin {
    float x = 0, y = 0, restX = 0, restY = 0;
    int mode = 0;
    float rotation = 0, scale = 1;
    float amount = 0, extent = 0;
};

enum PinMode { kPosition = 0, kAdvanced = 1, kStiff = 2, kBend = 3, kStarch = 4, kOverlap = 5 };

struct Sheet {
    int nx = 0, ny = 0;
    float left = 0, top = 0, cellW = 1, cellH = 1;
    std::vector<uint8_t> solid;

    bool filled(int i, int j) const { return i >= 0 && j >= 0 && i < nx && j < ny && solid[(size_t)(j * nx + i)]; }
};

struct Pose {
    std::vector<float> x, y, front;
    bool valid = false;
};

struct Spot {
    float at = 0, beyond = 0;
};

struct Start {
    float at = 0;
    bool flip = false;
};

struct Bend {
    std::vector<double> x, y, cx, cy;
    double centerX = 0, centerY = 0, ar = 1, ai = 0, tx = 0, ty = 0, power = 0.75;
};

constexpr int kMaxPins = 32;
constexpr double kMergeDistance = 0.5;

Spot Along(float distance, float length, bool closed);
float Anchor(int align, float left, float right);
Start TopStart(const std::vector<float>& x, const std::vector<float>& y, float length);
bool AtRest(const std::vector<Pin>& pins);
double Power(float falloff);
Bend Solve(const std::vector<Pin>& pins, float falloff);
void Source(const Bend& bend, double x, double y, double* sourceX, double* sourceY);
std::vector<float> MeshAngles(const std::vector<Pin>& pins);
void MeshSource(const std::vector<Pin>& pins, const std::vector<float>& angles, float falloff, double x, double y, double* sourceX, double* sourceY);

struct Bins {
    int size = 0, slots = 0;
    float left = 0, top = 0, width = 1, height = 1;
    std::vector<int> cells;
};

Bins Sorted(const Sheet& sheet, const Pose& pose, int size, int slots);
bool Moved(const std::vector<Pin>& pins);
Pose Rigid(const Sheet& sheet, const std::vector<Pin>& pins);
bool Forward(const Sheet& sheet, const Pose& pose, float restX, float restY, float* x, float* y);
bool Backward(const Sheet& sheet, const Pose& pose, float x, float y, float* restX, float* restY);

}
