#include "warp.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <utility>
#include <vector>

using namespace am::warp;

static int failures = 0;

static void check(bool ok, const char* what) {
    if (!ok) {
        printf("FAIL %s\n", what);
        failures++;
    }
}

static bool near(float a, float b, float e = 1e-3f) { return std::fabs(a - b) < e; }

static Start top(const std::vector<std::pair<float, float>>& corners, int n = 256) {
    std::vector<float> lengths;
    float length = 0;
    for (size_t i = 0; i < corners.size(); i++) {
        const auto [ax, ay] = corners[i];
        const auto [bx, by] = corners[(i + 1) % corners.size()];
        lengths.push_back(std::hypot(bx - ax, by - ay));
        length += lengths.back();
    }
    std::vector<float> x, y;
    for (int k = 0; k < n; k++) {
        float d = length * k / n;
        size_t i = 0;
        while (d > lengths[i]) d -= lengths[i++];
        const auto [ax, ay] = corners[i];
        const auto [bx, by] = corners[(i + 1) % corners.size()];
        x.push_back(ax + (bx - ax) * d / lengths[i]);
        y.push_back(ay + (by - ay) * d / lengths[i]);
    }
    return TopStart(x, y, length);
}

static Start circle(float from, float turn, int n = 256) {
    std::vector<float> x, y;
    for (int k = 0; k < n; k++) {
        const float a = from + turn * 2 * (float)M_PI * k / n;
        x.push_back(100 * std::cos(a));
        y.push_back(100 * std::sin(a));
    }
    return TopStart(x, y, 200 * (float)M_PI);
}

static void source(const std::vector<Pin>& pins, float x, float y, float* sx, float* sy, float falloff = 1) {
    double dx, dy;
    Source(Solve(pins, falloff), x, y, &dx, &dy);
    *sx = (float)dx;
    *sy = (float)dy;
}

static Sheet sheetOf(int nx, int ny, float cell) {
    Sheet s;
    s.nx = nx;
    s.ny = ny;
    s.cellW = s.cellH = cell;
    s.solid.assign((size_t)(nx * ny), 1);
    return s;
}

static Pin pinOf(float restX, float restY, float x, float y, int mode = kPosition, float rotation = 0, float scale = 1, float amount = 0, float extent = 0) {
    return {x, y, restX, restY, mode, rotation, scale, amount, extent};
}

static double worstStretch(const Sheet& s, const Pose& p, float fromX, float toX) {
    double worst = 0;
    const int wide = s.nx + 1;
    for (int j = 0; j <= s.ny; j++) for (int i = 0; i < s.nx; i++) {
        const float at = s.left + s.cellW * (i + 0.5f);
        const int k = j * wide + i;
        if (at >= fromX && at <= toX) worst = std::max(worst, std::fabs(std::hypot(p.x[k + 1] - p.x[k], p.y[k + 1] - p.y[k]) / s.cellW - 1.0));
    }
    return worst;
}

static void rigid() {
    const Sheet bar = sheetOf(40, 6, 10);
    float x, y;
    {
        const Pose still = Rigid(bar, {pinOf(20, 30, 20, 30), pinOf(200, 30, 200, 30), pinOf(380, 30, 380, 30)});
        double worst = 0;
        for (int j = 0; j <= 6; j++) for (int i = 0; i <= 40; i++) worst = std::max(worst, (double)std::hypot(still.x[j * 41 + i] - i * 10, still.y[j * 41 + i] - j * 10));
        check(still.valid && worst < 1e-2, "rigid: pins at rest leave the picture alone");
        const Pose moved = Rigid(bar, {pinOf(20, 30, 70, 60)});
        worst = 0;
        for (int j = 0; j <= 6; j++) for (int i = 0; i <= 40; i++) worst = std::max(worst, (double)std::hypot(moved.x[j * 41 + i] - i * 10 - 50, moved.y[j * 41 + i] - j * 10 - 30));
        check(moved.valid && worst < 1e-2, "rigid: one pin carries the whole picture without bending it");
    }
    const std::vector<Pin> elbow = {pinOf(20, 30, 20, 30), pinOf(200, 30, 200, 30), pinOf(380, 30, 200, 210)};
    {
        const Pose arm = Rigid(bar, elbow);
        for (const Pin& p : elbow) check(Forward(bar, arm, p.restX, p.restY, &x, &y) && std::hypot(x - p.x, y - p.y) < 0.5, "rigid: the picture under a pin goes with the pin");
        check(worstStretch(bar, arm, 0, 80) < 0.12 && worstStretch(bar, arm, 320, 400) < 0.12, "rigid: both ends of a bent arm keep their length");
        float ux, uy, lx, ly;
        bool thick = true;
        for (float at : {60.0f, 120.0f, 180.0f, 240.0f, 300.0f}) thick = thick && Forward(bar, arm, at, 0, &ux, &uy) && Forward(bar, arm, at, 60, &lx, &ly) && std::fabs(std::hypot(ux - lx, uy - ly) - 60) < 8;
        check(thick, "rigid: a bent arm keeps its thickness");
        check(Forward(bar, arm, 330, 40, &x, &y), "rigid: a point can be followed");
        float rx, ry;
        check(Backward(bar, arm, x, y, &rx, &ry) && near(rx, 330, 0.05f) && near(ry, 40, 0.05f), "rigid: and found back");
        check(!Backward(bar, arm, 390, 30, &rx, &ry), "rigid: nothing is left where the arm was");
    }
    {
        double jump = 0;
        std::vector<Pin> pins = elbow;
        Pose before = Rigid(bar, pins);
        for (int k = 1; k <= 60; k++) {
            const float angle = 1.5707964f + k * 0.02f;
            pins[2].x = 200 + 180 * std::cos(angle);
            pins[2].y = 30 + 180 * std::sin(angle);
            const Pose now = Rigid(bar, pins);
            for (size_t i = 0; i < now.x.size(); i++) jump = std::max(jump, (double)std::hypot(now.x[i] - before.x[i], now.y[i] - before.y[i]));
            before = now;
        }
        check(jump < 8, "rigid: a pin that moves smoothly moves the picture smoothly");
        const Pose again = Rigid(bar, pins);
        check(again.x == before.x && again.y == before.y, "rigid: the same pins always give the same picture");
    }
    {
        Sheet cut = bar;
        for (int j = 0; j < 6; j++) cut.solid[(size_t)(j * 40 + 25)] = 0;
        const Pose split = Rigid(cut, {pinOf(20, 30, 20, 90), pinOf(150, 30, 150, 90)});
        check(Forward(cut, split, 350, 30, &x, &y) && std::hypot(x - 350, y - 30) < 0.01, "rigid: a part that hangs on nothing stays where it was");
        check(Forward(cut, split, 100, 30, &x, &y) && std::hypot(x - 100, y - 90) < 0.2, "rigid: and the other part moves");
    }
    {
        const Pose bent = Rigid(bar, {pinOf(20, 30, 20, 30), pinOf(60, 30, 60, 30), pinOf(360, 30, 0, 0, kBend, 60)});
        float ax = 0, ay = 0, bx = 0, by = 0;
        check(Forward(bar, bent, 350, 30, &ax, &ay) && Forward(bar, bent, 370, 30, &bx, &by), "rigid: a Bend pin solves");
        const double angle = std::atan2(by - ay, bx - ax) * 57.29577951;
        check(std::fabs(angle - 60) < 8, "rigid: a Bend pin turns its part and finds its own place");
        const Pose big = Rigid(bar, {pinOf(20, 30, 20, 30), pinOf(360, 30, 360, 30, kAdvanced, 0, 1.5f)});
        Forward(bar, big, 350, 30, &ax, &ay);
        Forward(bar, big, 370, 30, &bx, &by);
        check(std::hypot(bx - ax, by - ay) > 26, "rigid: an Advanced pin grows its part");
        const Pose free = Rigid(bar, {pinOf(200, 30, 0, 0, kBend, 90)});
        Forward(bar, free, 100, 30, &ax, &ay);
        Forward(bar, free, 300, 30, &bx, &by);
        check(std::fabs(std::atan2(by - ay, bx - ax) * 57.29577951 - 90) < 10, "rigid: a lone Bend pin turns the whole picture");
    }
    {
        const std::vector<Pin> plain = {pinOf(20, 30, 20, 30), pinOf(60, 30, 60, 30), pinOf(340, 30, 200, 210), pinOf(380, 30, 200, 250)};
        std::vector<Pin> starched = plain;
        starched.push_back(pinOf(200, 30, 0, 0, kStarch, 0, 1, 1, 60));
        const auto curl = [&](const std::vector<Pin>& pins) {
            const Pose p = Rigid(bar, pins);
            float ax = 0, ay = 0, bx = 0, by = 0, cx = 0, cy = 0, dx = 0, dy = 0;
            Forward(bar, p, 150, 30, &ax, &ay);
            Forward(bar, p, 170, 30, &bx, &by);
            Forward(bar, p, 230, 30, &cx, &cy);
            Forward(bar, p, 250, 30, &dx, &dy);
            return std::fabs(std::atan2(dy - cy, dx - cx) - std::atan2(by - ay, bx - ax));
        };
        check(curl(starched) < 0.6 * curl(plain), "rigid: a Starch pin keeps its part from bending");
    }
    {
        const std::vector<Pin> folded = {pinOf(20, 30, 20, 30), pinOf(200, 30, 200, 30), pinOf(380, 30, 40, 40)};
        float rx, ry;
        std::vector<Pin> lifted = folded, lowered = folded;
        lifted.push_back(pinOf(340, 30, 0, 0, kOverlap, 0, 1, 50, 90));
        lowered.push_back(pinOf(340, 30, 0, 0, kOverlap, 0, 1, -50, 90));
        const Pose over = Rigid(bar, lifted), under = Rigid(bar, lowered);
        check(Forward(bar, over, 340, 30, &x, &y) && Backward(bar, over, x, y, &rx, &ry) && rx > 250, "rigid: an Overlap pin brings its part to the front");
        check(Backward(bar, under, x, y, &rx, &ry) && rx < 200, "rigid: or sends it behind");
    }
    {
        const Pose arm = Rigid(bar, elbow);
        const Bins bins = Sorted(bar, arm, 64, 16);
        int missed = 0, most = 0;
        for (int k = 0; k < 4000; k++) {
            const float px = bins.left + bins.width * ((k * 37) % 4000 + 0.5f) / 4000, py = bins.top + bins.height * ((k * 1009) % 4000 + 0.5f) / 4000;
            float rx, ry;
            if (!Backward(bar, arm, px, py, &rx, &ry)) continue;
            const int cell = std::min(5, (int)(ry / 10)) * 40 + std::min(39, (int)(rx / 10));
            const int* slot = &bins.cells[(size_t)(((int)((py - bins.top) / bins.height * 64) * 64 + (int)((px - bins.left) / bins.width * 64)) * 16)];
            if (std::find(slot, slot + 16, cell) == slot + 16 && std::fabs(rx / 10 - std::round(rx / 10)) > 1e-3 && std::fabs(ry / 10 - std::round(ry / 10)) > 1e-3) missed++;
        }
        for (size_t b = 0; b < 64 * 64; b++) most = std::max(most, (int)std::count_if(bins.cells.begin() + (long)b * 16, bins.cells.begin() + (long)(b + 1) * 16, [](int c) { return c >= 0; }));
        check(!missed && most < 16, "rigid: the lookup table holds every part of the mesh");
        check(!Moved({pinOf(1, 2, 1, 2), pinOf(5, 5, 9, 9, kStiff), pinOf(5, 5, 9, 9, kBend)}) && Moved({pinOf(5, 5, 5, 5, kBend, 3)}), "rigid: only pins that do something count as moved");
    }
    {
        Sheet stick = sheetOf(5, 24, 208.0f / 24);
        const Pose pulled = Rigid(stick, {pinOf(26, 4, 26, 4), pinOf(26, 105, 26, 105), pinOf(22, 200, 22, 247)});
        float ax, ay, bx, by, cx, cy;
        check(Forward(stick, pulled, 1, 204, &ax, &ay) && Forward(stick, pulled, 22, 204, &bx, &by) && Forward(stick, pulled, 42, 204, &cx, &cy) && by - ay < 6 && by - cy < 6, "rigid: a pulled end stays flat and does not turn into a spike");
    }
    {
        check(!Rigid(Sheet(), {}).valid && Rigid(bar, {pinOf(NAN, 0, 0, 0)}).valid, "rigid: empty meshes and broken pins do no harm");
        const Pose crowd = Rigid(bar, {pinOf(50, 30, 50, 30), pinOf(50, 30, 90, 30), pinOf(-900, 4000, 0, 0)});
        check(crowd.valid, "rigid: contradicting and far away pins stay finite");
    }
}

int main() {
    {
        const Spot a = Along(50, 100, false), b = Along(-20, 100, false), c = Along(130, 100, false);
        check(near(a.at, 50) && near(a.beyond, 0), "inside an open path");
        check(near(b.at, 0) && near(b.beyond, -20), "before the start of an open path continues along the first tangent");
        check(near(c.at, 100) && near(c.beyond, 30), "past the end of an open path continues along the last tangent");
        const Spot d = Along(-20, 100, true), e = Along(250, 100, true);
        check(near(d.at, 80) && near(d.beyond, 0), "a closed path wraps backwards");
        check(near(e.at, 50) && near(e.beyond, 0), "a closed path wraps forwards");
        check(near(Along(5, 0, false).at, 0) && near(Along(NAN, 10, true).at, 0), "an empty path or a bad distance stays at the start");
        check(near(Anchor(0, 10, 30), 10) && near(Anchor(1, 10, 30), 20) && near(Anchor(2, 10, 30), 30), "left, centre and right anchors");
    }
    {
        const float quarter = 50 * (float)M_PI;
        const Start a = circle(-(float)M_PI / 2, 1), b = circle(0, 1), c = circle(0, -1), d = circle(0.3f, 1, 97);
        check((near(a.at, 0, 0.05f) || near(a.at, 4 * quarter, 0.05f)) && !a.flip, "a clockwise circle from 12 o'clock has its top at the start");
        check(near(b.at, 3 * quarter, 0.05f) && !b.flip, "a clockwise circle from 3 o'clock has its top three quarters along");
        check(near(c.at, quarter, 0.05f) && c.flip, "an anticlockwise circle is flipped and its top is a quarter along");
        check(near(d.at, 3 * quarter - 30, 0.5f) && !d.flip, "the top of a circle sampled away from it is found between the samples");
        const Start e = top({{0, 0}, {200, 0}, {200, 100}, {0, 100}}), f = top({{0, 100}, {0, 0}, {200, 0}, {200, 100}});
        const Start g = top({{100, 0}, {200, 0}, {200, 100}, {0, 100}, {0, 0}}), h = top({{0, 0}, {0, 100}, {200, 100}, {200, 0}});
        check(near(e.at, 100, 1.5f) && !e.flip, "a rectangle from its top-left corner has its top in the middle of the top edge");
        check(near(f.at, 200, 1.5f) && !f.flip, "a rectangle from its bottom-left corner has its top in the middle of the top edge");
        check((near(g.at, 0, 1.5f) || near(g.at, 600, 1.5f)) && !g.flip, "a top edge across the start of the path is found");
        check(near(h.at, 500, 1.5f) && h.flip, "an anticlockwise rectangle is flipped");
        check(near(TopStart({1, 2}, {1, 2}, 5).at, 0) && near(TopStart({}, {}, 0).at, 0), "too few samples or no length give the start");
    }
    {
        float x, y;
        source({}, 12, 34, &x, &y);
        check(near(x, 12) && near(y, 34), "no pins: nothing moves");
        const std::vector<Pin> rest = {{10, 10, 10, 10}, {90, 20, 90, 20}, {50, 80, 50, 80}};
        check(AtRest(rest), "pins where they were placed are at rest");
        for (float px : {0.0f, 33.0f, 70.0f}) {
            source(rest, px, 41, &x, &y);
            check(near(x, px, 1e-2f) && near(y, 41, 1e-2f), "pins at rest leave every point where it is");
        }
        const std::vector<Pin> one = {{60, 50, 40, 50}};
        source(one, 100, 100, &x, &y);
        check(near(x, 80) && near(y, 100), "one moved pin moves the whole picture with it");
        const std::vector<Pin> moved = {{0, 0, 0, 0}, {120, 0, 100, 0}, {0, 100, 0, 100}};
        for (const Pin& p : moved) {
            source(moved, p.x, p.y, &x, &y);
            check(near(x, p.restX, 0.05f) && near(y, p.restY, 0.05f), "the picture under a pin comes from where the pin was placed");
        }
        const std::vector<Pin> turned = {{0, 0, 0, 0}, {0, 100, 100, 0}};
        source(turned, 0, 50, &x, &y);
        check(near(x, 50, 0.5f) && near(y, 0, 0.5f), "two pins turn the picture rigidly between them");
        const std::vector<Pin> same = {{30, 30, 10, 10}, {30, 30, 10, 10}};
        source(same, 50, 50, &x, &y);
        check(near(x, 30) && near(y, 30), "pins on top of each other act as one pin");
        const std::vector<Pin> stacked = {{30, 30, 10, 10}, {30, 30, 20, 10}};
        source(stacked, 50, 50, &x, &y);
        check(std::isfinite(x) && std::isfinite(y), "contradicting pins on one spot stay finite");
        float a, b, c, d;
        source(moved, 60.0f, 40.0f, &a, &b);
        source(moved, 60.01f, 40.0f, &c, &d);
        check(near(a, c, 0.05f) && near(b, d, 0.05f), "the warp is smooth");
        source(moved, 60, 40, &a, &b, 0.5f);
        source(moved, 60, 40, &c, &d, 3.0f);
        check(!(near(a, c, 1e-3f) && near(b, d, 1e-3f)), "falloff changes how far a pin reaches");
        std::vector<Pin> many;
        for (int i = 0; i < 40; i++) many.push_back({(float)i * 3, 0, (float)i * 3, 0});
        many.back().x += 50;
        source(many, 10, 10, &x, &y);
        check(near(x, 10, 1e-2f) && near(y, 10, 1e-2f), "pins after the 32nd are ignored");
    }
    {
        const std::vector<Pin> bent = {{0, 0, 0, 0}, {150, 30, 100, 0}, {50, 120, 40, 100}, {200, 200, 210, 190}};
        const std::vector<Pin> pair = {{10, 10, 10, 10}, {90, 20, 95, 30}, {50, 80, 50, 80}, {50.2f, 80.1f, 40, 70}};
        struct Fixture {
            const std::vector<Pin>* pins;
            float falloff, x, y, sx, sy;
        };
        const Fixture fixtures[] = {{&bent, 1, 70, 40, 45.8442f, 21.5051f}, {&bent, 0.1f, -30, 160, -5.7997f, 154.4276f},
                                    {&bent, 4, 120, 90, 93.4713f, 66.2163f}, {&pair, 2, 60, 60, 57.8627f, 59.4605f}};
        float x, y;
        for (const Fixture& f : fixtures) {
            source(*f.pins, f.x, f.y, &x, &y, f.falloff);
            check(near(x, f.sx, 2e-3f) && near(y, f.sy, 2e-3f), "the warp matches the shared fixture the Kotlin copy also checks");
        }
        check(Power(1) == 0.75 && Power(NAN) == 0.75 && near((float)Power(-5), (float)Power(0.1f), 1e-6f) && Power(99) == Power(4), "falloff is clamped and NaN means 1");
        const std::vector<Pin> held = {{0, 0, 0, 0}, {400, 0, 400, 0}, {200, 300, 200, 200}};
        for (float falloff : {0.1f, 0.25f, 0.5f, 1.0f, 2.0f, 4.0f}) {
            bool still = true;
            for (float d : {0.0f, 0.5f, 2.0f}) {
                source(held, d, 0, &x, &y, falloff);
                still = still && std::hypot(x - d, y) < 0.1f;
                source(held, 400 - d, 0, &x, &y, falloff);
                still = still && std::hypot(x - 400 + d, y) < 0.1f;
            }
            source(held, 200.3f, 300, &x, &y, falloff);
            check(still && std::hypot(x - 200.3f, y - 200) < 0.05f, "at every falloff unmoved pins hold the picture and a moved pin carries it");
        }
        for (float falloff : {0.1f, 1.0f, 4.0f}) {
            const Bend before = Solve(bent, falloff);
            double rx, ry;
            Source(before, 70, 40, &rx, &ry);
            std::vector<Pin> added = bent;
            added.push_back({70, 40, (float)rx, (float)ry});
            const Bend after = Solve(added, falloff);
            double worst = 0;
            for (int gx = -100; gx <= 300; gx += 10) {
                for (int gy = -100; gy <= 300; gy += 10) {
                    double ax, ay, bx, by;
                    Source(before, gx, gy, &ax, &ay);
                    Source(after, gx, gy, &bx, &by);
                    worst = std::max(worst, std::hypot(ax - bx, ay - by));
                }
            }
            check(worst < 1e-3, "a pin added where the warp already puts the picture moves nothing anywhere");
        }
        const Bend merged = Solve({{30, 30, 10, 10}, {30.2f, 30, 20, 10}, {200, 30, 200, 30}}, 1);
        check(merged.cx.size() == 2, "pins closer than half a unit act as one pin");
        for (float scale : {1.0f, 1e-3f, 1e3f}) {
            std::vector<Pin> far;
            for (const Pin& p : bent) far.push_back({p.x * scale, p.y * scale, p.restX * scale, p.restY * scale});
            source(far, 1e6f, -1e6f, &x, &y, 4);
            check(std::isfinite(x) && std::isfinite(y), "far from tiny or huge pins the warp stays finite at the highest falloff");
        }
    }
    rigid();
    if (failures) {
        printf("%d warp check(s) failed\n", failures);
        return 1;
    }
    printf("warp: all checks passed\n");
    return 0;
}
