#include "warp.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <memory>

namespace am::warp {

Spot Along(float distance, float length, bool closed) {
    if (!(length > 0) || !std::isfinite(distance)) return {0, 0};
    if (closed) {
        float d = std::fmod(distance, length);
        if (d < 0) d += length;
        return {std::min(d, length), 0};
    }
    if (distance < 0) return {0, distance};
    if (distance > length) return {length, distance - length};
    return {distance, 0};
}

float Anchor(int align, float left, float right) {
    if (align <= 0) return left;
    if (align >= 2) return right;
    return (left + right) / 2;
}

Start TopStart(const std::vector<float>& x, const std::vector<float>& y, float length) {
    const size_t n = std::min(x.size(), y.size());
    if (n < 3 || !(length > 0)) return {};
    double area = 0;
    size_t lowest = 0;
    for (size_t i = 0; i < n; i++) {
        const size_t j = (i + 1) % n;
        area += (double)x[i] * y[j] - (double)x[j] * y[i];
        if (y[i] < y[lowest]) lowest = i;
    }
    const float near = length * 1e-6f + 1e-4f;
    double c = 0, s = 0;
    int ties = 0;
    for (size_t i = 0; i < n; i++) {
        if (!(y[i] <= y[lowest] + near)) continue;
        const double angle = 2 * M_PI * i / n;
        c += std::cos(angle);
        s += std::sin(angle);
        ties++;
    }
    double step = std::atan2(s, c) / (2 * M_PI) * n;
    if (ties == 1) {
        const float before = y[(lowest + n - 1) % n], at = y[lowest], after = y[(lowest + 1) % n];
        const float bend = before - 2 * at + after;
        step = lowest + (bend > 0 ? std::clamp(0.5f * (before - after) / bend, -0.5f, 0.5f) : 0.0f);
    }
    const double turn = std::fmod(step / n + 1, 1.0);
    return {(float)(turn * length), area < 0};
}

bool AtRest(const std::vector<Pin>& pins) {
    return std::all_of(pins.begin(), pins.end(), [](const Pin& p) { return std::fabs(p.x - p.restX) < 1e-4f && std::fabs(p.y - p.restY) < 1e-4f; });
}

double Power(float falloff) {
    const double a = std::clamp(std::isfinite(falloff) ? (double)falloff : 1.0, 0.1, 4.0);
    return 0.5 + 0.5 / (1 + a);
}

static bool SolveLinear(std::vector<double>& a, std::vector<double>& b, int n) {
    for (int c = 0; c < n; c++) {
        int best = c;
        for (int r = c + 1; r < n; r++) {
            if (std::fabs(a[r * n + c]) > std::fabs(a[best * n + c])) best = r;
        }
        if (!(std::fabs(a[best * n + c]) > 1e-300)) return false;
        if (best != c) {
            for (int k = 0; k < n; k++) std::swap(a[c * n + k], a[best * n + k]);
            std::swap(b[c], b[best]);
        }
        for (int r = c + 1; r < n; r++) {
            const double f = a[r * n + c] / a[c * n + c];
            if (f == 0) continue;
            for (int k = c; k < n; k++) a[r * n + k] -= f * a[c * n + k];
            b[r] -= f * b[c];
        }
    }
    for (int c = n - 1; c >= 0; c--) {
        double s = b[c];
        for (int k = c + 1; k < n; k++) s -= a[c * n + k] * b[k];
        b[c] = s / a[c * n + c];
        if (!std::isfinite(b[c])) return false;
    }
    return true;
}

Bend Solve(const std::vector<Pin>& pins, float falloff) {
    Bend bend;
    bend.power = Power(falloff);
    struct Group {
        double firstX, firstY, x = 0, y = 0, restX = 0, restY = 0;
        int count = 0;
    };
    std::vector<Group> groups;
    const size_t used = std::min(pins.size(), (size_t)kMaxPins);
    for (size_t i = 0; i < used; i++) {
        const Pin& p = pins[i];
        auto g = std::find_if(groups.begin(), groups.end(), [&](const Group& other) {
            const double dx = p.x - other.firstX, dy = p.y - other.firstY;
            return dx * dx + dy * dy < kMergeDistance * kMergeDistance;
        });
        if (g == groups.end()) g = groups.insert(groups.end(), Group{p.x, p.y});
        g->x += p.x;
        g->y += p.y;
        g->restX += p.restX;
        g->restY += p.restY;
        g->count++;
    }
    const int n = (int)groups.size();
    if (n == 0) return bend;
    double qx0 = 0, qy0 = 0;
    for (const Group& g : groups) {
        bend.centerX += g.x / g.count / n;
        bend.centerY += g.y / g.count / n;
    }
    std::vector<double> qx, qy;
    for (const Group& g : groups) {
        bend.x.push_back(g.x / g.count - bend.centerX);
        bend.y.push_back(g.y / g.count - bend.centerY);
        qx.push_back(g.restX / g.count - bend.centerX);
        qy.push_back(g.restY / g.count - bend.centerY);
        qx0 += (qx.back() - bend.x.back()) / n;
        qy0 += (qy.back() - bend.y.back()) / n;
    }
    bend.tx = qx0;
    bend.ty = qy0;
    if (n == 1) {
        bend.x.clear();
        bend.y.clear();
        return bend;
    }
    const int m = 2 * n + 4;
    std::vector<double> a(m * m, 0.0), b(m, 0.0);
    for (int i = 0; i < n; i++) {
        for (int j = 0; j < n; j++) {
            const double dx = bend.x[i] - bend.x[j], dy = bend.y[i] - bend.y[j];
            const double k = i == j ? 0 : std::pow(dx * dx + dy * dy, bend.power);
            a[2 * i * m + 2 * j] = k;
            a[(2 * i + 1) * m + 2 * j + 1] = k;
        }
        const double rowX[4] = {bend.x[i], -bend.y[i], 1, 0}, rowY[4] = {bend.y[i], bend.x[i], 0, 1};
        for (int k = 0; k < 4; k++) {
            a[2 * i * m + 2 * n + k] = a[(2 * n + k) * m + 2 * i] = rowX[k];
            a[(2 * i + 1) * m + 2 * n + k] = a[(2 * n + k) * m + 2 * i + 1] = rowY[k];
        }
        b[2 * i] = qx[i];
        b[2 * i + 1] = qy[i];
    }
    if (!SolveLinear(a, b, m)) {
        bend.x.clear();
        bend.y.clear();
        return bend;
    }
    for (int i = 0; i < n; i++) {
        bend.cx.push_back(b[2 * i]);
        bend.cy.push_back(b[2 * i + 1]);
    }
    bend.ar = b[2 * n];
    bend.ai = b[2 * n + 1];
    bend.tx = b[2 * n + 2];
    bend.ty = b[2 * n + 3];
    return bend;
}

void Source(const Bend& bend, double x, double y, double* sourceX, double* sourceY) {
    const double vx = x - bend.centerX, vy = y - bend.centerY;
    double sx = bend.ar * vx - bend.ai * vy + bend.tx, sy = bend.ai * vx + bend.ar * vy + bend.ty;
    for (size_t i = 0; i < bend.cx.size(); i++) {
        const double dx = bend.x[i] - vx, dy = bend.y[i] - vy, r = std::pow(dx * dx + dy * dy, bend.power);
        sx += bend.cx[i] * r;
        sy += bend.cy[i] * r;
    }
    *sourceX = sx + bend.centerX;
    *sourceY = sy + bend.centerY;
}

std::vector<float> MeshAngles(const std::vector<Pin>& pins) {
    std::vector<float> angles(pins.size() * 2, 0);
    for (size_t i = 0; i < pins.size(); i++) {
        const Pin& p = pins[i];
        if (p.mode == 1) { angles[2 * i] = -p.rotation * 0.01745329252f; continue; }
        if (p.mode == 2 || std::hypot(p.x - p.restX, p.y - p.restY) < 1e-4f) continue;
        double best = 1e100;
        for (size_t j = 0; j < pins.size(); j++) {
            if (i == j) continue;
            const Pin& q = pins[j];
            const double rx = q.restX - p.restX, ry = q.restY - p.restY;
            const double dx = q.x - p.x, dy = q.y - p.y;
            const double r = rx * rx + ry * ry;
            if (r < best && r > 1e-4 && dx * dx + dy * dy > 1e-4) {
                best = r;
                angles[2 * i] = (float)(std::atan2(ry, rx) - std::atan2(dy, dx));
            }
        }
    }
    for (size_t i = 0; i < pins.size(); i++) {
        const float a = angles[2 * i];
        angles[2 * i] = std::cos(a);
        angles[2 * i + 1] = std::sin(a);
    }
    return angles;
}

void MeshSource(const std::vector<Pin>& pins, const std::vector<float>& angles, float falloff, double x, double y, double* sourceX, double* sourceY) {
    if (pins.empty()) { *sourceX = x; *sourceY = y; return; }
    double sum = 0, sx = 0, sy = 0;
    const double power = std::clamp(std::isfinite(falloff) ? (double)falloff : 1.0, 0.1, 4.0) * 0.5 + 0.75;
    for (size_t i = 0; i < pins.size(); i++) {
        const Pin& p = pins[i];
        const double dx = x - p.x, dy = y - p.y, r = dx * dx + dy * dy;
        if (r < 1e-12) { *sourceX = p.restX; *sourceY = p.restY; return; }
        const double weight = power == 1.25 ? 1 / (r * std::sqrt(std::sqrt(r))) : 1 / std::pow(r, power);
        const double c = angles[2 * i], s = angles[2 * i + 1];
        const double scale = p.mode == 1 ? 1.0 / p.scale : 1.0;
        sx += weight * (p.restX + scale * (c * dx - s * dy));
        sy += weight * (p.restY + scale * (s * dx + c * dy));
        sum += weight;
    }
    *sourceX = sx / sum;
    *sourceY = sy / sum;
}

namespace {

constexpr int kRigidSteps = 30;
constexpr double kPinWeight = 1e4, kLoose = 1e-6, kHeldEdge = 8, kPatchEdge = 3, kStarchEdge = 30;
constexpr float kTurnReach = 0.06f, kPatchReach = 0.12f;

struct Edge {
    int a, b;
    double dx, dy, w;
};

struct Hold {
    int node[3];
    double part[3];
    double x, y;
};

struct Net {
    std::vector<int> number, nodes;
    std::vector<Edge> edges;
    std::vector<double> restX, restY;
    int band = 0;
};

bool Holds(int mode) { return mode == kPosition || mode == kAdvanced || mode == kStiff; }
bool Turns(int mode) { return mode == kAdvanced || mode == kBend || mode == kStiff; }

double RestX(const Sheet& s, int i) { return s.left + (double)s.cellW * i; }
double RestY(const Sheet& s, int j) { return s.top + (double)s.cellH * j; }

bool NearestCell(const Sheet& s, float x, float y, int* ci, int* cj) {
    const int hi = (int)std::floor((x - s.left) / s.cellW), hj = (int)std::floor((y - s.top) / s.cellH);
    if (s.filled(hi, hj)) {
        *ci = hi;
        *cj = hj;
        return true;
    }
    double best = 1e300;
    for (int j = 0; j < s.ny; j++) for (int i = 0; i < s.nx; i++) {
        if (!s.filled(i, j)) continue;
        const double l = RestX(s, i), t = RestY(s, j);
        const double dx = std::max({l - x, 0.0, x - l - s.cellW}), dy = std::max({t - y, 0.0, y - t - s.cellH});
        const double d = dx * dx + dy * dy;
        if (d < best) {
            best = d;
            *ci = i;
            *cj = j;
        }
    }
    return best < 1e300;
}

bool Corners(const Sheet& s, float x, float y, int node[3], double part[3]) {
    int i = 0, j = 0;
    if (!std::isfinite(x) || !std::isfinite(y) || !NearestCell(s, x, y, &i, &j)) return false;
    const double u = (x - RestX(s, i)) / s.cellW, v = (y - RestY(s, j)) / s.cellH;
    const int wide = s.nx + 1, a = j * wide + i;
    node[1] = a + 1;
    node[2] = a + wide;
    if (u + v <= 1) {
        node[0] = a;
        part[0] = 1 - u - v;
        part[1] = u;
        part[2] = v;
    } else {
        node[0] = a + wide + 1;
        part[0] = u + v - 1;
        part[1] = 1 - v;
        part[2] = 1 - u;
    }
    return true;
}

double Across(const Sheet& s, const Pin& pin) {
    int ci = 0, cj = 0;
    if (!NearestCell(s, pin.restX, pin.restY, &ci, &cj)) return 0;
    const double x = std::clamp((double)pin.restX, RestX(s, ci), RestX(s, ci + 1)), y = std::clamp((double)pin.restY, RestY(s, cj), RestY(s, cj + 1));
    const double span = std::max(s.cellW * s.nx, s.cellH * s.ny), step = std::min(s.cellW, s.cellH) / 4;
    double least = span;
    for (int k = 0; k < 2; k++) {
        double far = 0;
        for (int way : {-1, 1}) {
            for (double d = step; d <= span; d += step) {
                const double px = x + (k ? 0 : way * d), py = y + (k ? way * d : 0);
                if (!s.filled((int)std::floor((px - s.left) / s.cellW), (int)std::floor((py - s.top) / s.cellH))) break;
                far += step;
            }
        }
        least = std::min(least, far);
    }
    return least;
}

std::vector<double> Patches(const Sheet& s, const std::vector<Pin>& pins) {
    const double span = std::max(s.cellW * s.nx, s.cellH * s.ny), least = 1.5 * std::max(s.cellW, s.cellH);
    std::vector<double> out(pins.size(), 0.0);
    for (size_t i = 0; i < pins.size(); i++) {
        if (!Holds(pins[i].mode)) continue;
        double reach = std::min(0.75 * Across(s, pins[i]), kPatchReach * span);
        for (size_t j = 0; j < pins.size(); j++) {
            if (i == j || !Holds(pins[j].mode)) continue;
            const double far = std::hypot(pins[i].restX - pins[j].restX, pins[i].restY - pins[j].restY);
            if (far > 0.5) reach = std::min(reach, 0.4 * far);
        }
        out[i] = std::max(reach, least);
    }
    return out;
}

Net Weave(const Sheet& s, const std::vector<Pin>& pins) {
    Net net;
    const int wide = s.nx + 1, high = s.ny + 1;
    std::vector<uint8_t> used((size_t)(wide * high), 0);
    for (int j = 0; j < s.ny; j++) for (int i = 0; i < s.nx; i++) {
        if (!s.filled(i, j)) continue;
        const int a = j * wide + i;
        used[a] = used[a + 1] = used[a + wide] = used[a + wide + 1] = 1;
    }
    net.number.assign(used.size(), -1);
    const auto take = [&](int i, int j) {
        const int k = j * wide + i;
        if (!used[k]) return;
        net.number[k] = (int)net.nodes.size();
        net.nodes.push_back(k);
        net.restX.push_back(RestX(s, i));
        net.restY.push_back(RestY(s, j));
    };
    if (s.nx <= s.ny) for (int j = 0; j < high; j++) for (int i = 0; i < wide; i++) take(i, j);
    else for (int i = 0; i < wide; i++) for (int j = 0; j < high; j++) take(i, j);
    const float reach = std::max({1.5f * s.cellW, 1.5f * s.cellH, kTurnReach * std::max(s.cellW * s.nx, s.cellH * s.ny)});
    const std::vector<double> patches = Patches(s, pins);
    const auto join = [&](int p, int q, double w) {
        const int a = net.number[p], b = net.number[q];
        const double mx = (net.restX[a] + net.restX[b]) / 2, my = (net.restY[a] + net.restY[b]) / 2;
        double stiff = 1;
        for (size_t i = 0; i < pins.size(); i++) {
            const Pin& pin = pins[i];
            const double far = std::hypot(mx - pin.restX, my - pin.restY);
            if (patches[i] > 0) stiff = std::max(stiff, 1 + kPatchEdge * std::clamp(1.5 - far / patches[i], 0.0, 1.0));
            if (pin.mode == kStarch && far <= pin.extent) stiff += kStarchEdge * pin.amount;
            else if (Turns(pin.mode) && far <= reach) stiff += kHeldEdge;
        }
        net.edges.push_back({a, b, net.restX[a] - net.restX[b], net.restY[a] - net.restY[b], w * std::max(stiff, 0.05)});
        net.band = std::max(net.band, std::abs(a - b));
    };
    for (int j = 0; j < s.ny; j++) for (int i = 0; i < s.nx; i++) {
        if (!s.filled(i, j)) continue;
        const int a = j * wide + i, b = a + 1, c = a + wide, d = c + 1;
        join(a, b, 0.5);
        join(c, d, 0.5);
        join(a, c, 0.5);
        join(b, d, 0.5);
        join(b, c, 0.25);
        join(a, d, 0.25);
    }
    return net;
}

struct Factor {
    int n = 0, band = 0;
    std::vector<double> a, down;

    double& at(int r, int c) { return a[(size_t)r * (band + 1) + (size_t)(c - r + band)]; }
    double at(int r, int c) const { return a[(size_t)r * (band + 1) + (size_t)(c - r + band)]; }

    bool settle() {
        for (int r = 0; r < n; r++) {
            const int first = std::max(0, r - band);
            for (int c = first; c <= r; c++) {
                double sum = at(r, c);
                for (int k = std::max(first, c - band); k < c; k++) sum -= at(r, k) * at(c, k);
                if (c < r) at(r, c) = sum / at(c, c);
                else {
                    if (!(sum > 1e-12)) return false;
                    at(r, r) = std::sqrt(sum);
                }
            }
        }
        return true;
    }

    void lay() {
        down.assign((size_t)n * (band + 1), 0.0);
        for (int r = 0; r < n; r++) for (int c = std::max(0, r - band); c <= r; c++) down[(size_t)c * (band + 1) + (size_t)(r - c)] = at(r, c);
    }

    void solve(std::vector<double>* b) const {
        double* x = b->data();
        for (int c = 0; c < n; c++) {
            const double* column = down.data() + (size_t)c * (band + 1);
            const double v = x[c] /= column[0];
            double* to = x + c;
            const int last = std::min(band, n - 1 - c);
            for (int k = 1; k <= last; k++) to[k] -= column[k] * v;
        }
        for (int r = n - 1; r >= 0; r--) {
            const double* row = a.data() + (size_t)r * (band + 1);
            const double v = x[r] /= row[band];
            const int first = std::max(0, band - r);
            double* to = x + r - band;
            for (int k = first; k < band; k++) to[k] -= row[k] * v;
        }
    }
};

struct Prepared {
    Sheet sheet;
    std::vector<Pin> pins;
    Net net;
    Factor factor;
    std::vector<uint8_t> loose;
    bool ok = false;
};

bool SameSheet(const Sheet& a, const Sheet& b) {
    return a.nx == b.nx && a.ny == b.ny && a.left == b.left && a.top == b.top && a.cellW == b.cellW && a.cellH == b.cellH && a.solid == b.solid;
}

bool SameRest(const std::vector<Pin>& a, const std::vector<Pin>& b) {
    return a.size() == b.size() && std::equal(a.begin(), a.end(), b.begin(), [](const Pin& p, const Pin& q) {
        return p.restX == q.restX && p.restY == q.restY && p.mode == q.mode && (p.mode != kStarch || (p.amount == q.amount && p.extent == q.extent));
    });
}

void Prepare(Prepared* out) {
    out->net = Weave(out->sheet, out->pins);
    const Net& net = out->net;
    const int n = (int)net.nodes.size();
    std::vector<int> root((size_t)n);
    for (int i = 0; i < n; i++) root[i] = i;
    const auto top = [&](int i) {
        while (root[i] != i) i = root[i] = root[root[i]];
        return i;
    };
    for (const Edge& e : net.edges) root[top(e.a)] = top(e.b);
    std::vector<uint8_t> held((size_t)n, 0), turned((size_t)n, 0);
    Factor& f = out->factor;
    f.n = n;
    f.band = std::max(net.band, 1);
    f.a.assign((size_t)n * (f.band + 1), 0.0);
    for (const Edge& e : net.edges) {
        f.at(e.a, e.a) += 2 * e.w;
        f.at(e.b, e.b) += 2 * e.w;
        f.at(std::max(e.a, e.b), std::min(e.a, e.b)) -= 2 * e.w;
    }
    for (const Pin& p : out->pins) {
        int node[3];
        double part[3];
        if (!(Holds(p.mode) || Turns(p.mode)) || !Corners(out->sheet, p.restX, p.restY, node, part)) continue;
        for (int& k : node) k = net.number[k];
        turned[top(node[0])] = 1;
        if (!Holds(p.mode)) continue;
        held[top(node[0])] = 1;
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
            if (node[c] <= node[r]) f.at(node[r], node[c]) += kPinWeight * part[r] * part[c];
        }
    }
    out->loose.assign((size_t)n, 0);
    for (int i = 0; i < n; i++) {
        if (held[top(i)]) continue;
        out->loose[i] = turned[top(i)] ? 1 : 2;
        f.at(i, i) += kLoose;
    }
    out->ok = n > 0 && f.settle();
    if (out->ok) f.lay();
}

const Prepared& PreparedFor(const Sheet& sheet, const std::vector<Pin>& pins) {
    thread_local std::vector<std::unique_ptr<Prepared>> kept;
    const auto hit = std::find_if(kept.begin(), kept.end(), [&](const auto& p) { return SameRest(p->pins, pins) && SameSheet(p->sheet, sheet); });
    if (hit != kept.end()) {
        std::rotate(hit, hit + 1, kept.end());
        return *kept.back();
    }
    if (kept.size() >= 6) kept.erase(kept.begin());
    kept.push_back(std::make_unique<Prepared>());
    Prepared& fresh = *kept.back();
    fresh.sheet = sheet;
    fresh.pins = pins;
    Prepare(&fresh);
    return fresh;
}

}

Pose Rigid(const Sheet& sheet, const std::vector<Pin>& given) {
    Pose pose;
    if (sheet.nx < 1 || sheet.ny < 1 || sheet.solid.size() != (size_t)(sheet.nx * sheet.ny)) return pose;
    const std::vector<Pin> pins(given.begin(), given.begin() + (std::ptrdiff_t)std::min(given.size(), (size_t)kMaxPins));
    const Prepared& ready = PreparedFor(sheet, pins);
    if (!ready.ok) return pose;
    const Net& net = ready.net;
    const int n = (int)net.nodes.size(), wide = sheet.nx + 1;
    const double span = std::max(sheet.cellW * sheet.nx, sheet.cellH * sheet.ny);
    const double reach = std::max({1.5 * sheet.cellW, 1.5 * sheet.cellH, (double)kTurnReach * span});
    std::vector<Hold> holds;
    for (const Pin& p : pins) {
        Hold h{};
        if (!Holds(p.mode) || !Corners(sheet, p.restX, p.restY, h.node, h.part)) continue;
        for (int& k : h.node) k = net.number[k];
        h.x = p.mode == kStiff ? p.restX : p.x;
        h.y = p.mode == kStiff ? p.restY : p.y;
        holds.push_back(h);
    }
    std::vector<double> c((size_t)n, 1.0), s((size_t)n, 0.0);
    std::vector<uint8_t> fixed((size_t)n, 0);
    const double soft = 1e-4 * span * span;
    for (int i = 0; i < n; i++) {
        const double x = net.restX[i], y = net.restY[i];
        double sum = 0, px = 0, py = 0, qx = 0, qy = 0, turnC = 0, turnS = 0;
        for (const Pin& p : pins) {
            const double dx = x - p.restX, dy = y - p.restY, w = 1 / (dx * dx + dy * dy + soft);
            if (Holds(p.mode)) {
                const bool still = p.mode == kStiff;
                sum += w;
                px += w * p.restX;
                py += w * p.restY;
                qx += w * (still ? p.restX : p.x);
                qy += w * (still ? p.restY : p.y);
            }
            if (Turns(p.mode) && dx * dx + dy * dy <= reach * reach && !fixed[i]) {
                const double angle = p.mode == kStiff ? 0 : p.rotation * 0.01745329251994, size = p.mode == kStiff ? 1 : p.scale;
                fixed[i] = 1;
                c[i] = size * std::cos(angle);
                s[i] = size * std::sin(angle);
            }
        }
        if (ready.loose[i] == 2) {
            fixed[i] = 1;
            c[i] = 1;
            s[i] = 0;
        }
        if (fixed[i]) continue;
        if (sum > 0) {
            px /= sum;
            py /= sum;
            qx /= sum;
            qy /= sum;
        }
        for (const Pin& p : pins) {
            const double dx = x - p.restX, dy = y - p.restY, w = 1 / (dx * dx + dy * dy + soft);
            if (Holds(p.mode)) {
                const bool still = p.mode == kStiff;
                const double ax = p.restX - px, ay = p.restY - py, bx = (still ? p.restX : p.x) - qx, by = (still ? p.restY : p.y) - qy;
                turnC += w * (ax * bx + ay * by);
                turnS += w * (ax * by - ay * bx);
            }
            if (p.mode == kAdvanced || p.mode == kBend) {
                const double angle = p.rotation * 0.01745329251994;
                turnC += w * 0.05 * span * span * std::cos(angle);
                turnS += w * 0.05 * span * span * std::sin(angle);
            }
        }
        const double size = std::hypot(turnC, turnS);
        if (size > 1e-9) {
            c[i] = turnC / size;
            s[i] = turnS / size;
        }
    }
    std::vector<double> x((size_t)n), y((size_t)n), dots((size_t)n), turns((size_t)n);
    for (int step = 0; step < kRigidSteps; step++) {
        if (step > 0) {
            std::fill(dots.begin(), dots.end(), 0.0);
            std::fill(turns.begin(), turns.end(), 0.0);
            for (const Edge& e : net.edges) {
                const double ex = x[e.a] - x[e.b], ey = y[e.a] - y[e.b];
                const double dot = e.w * (e.dx * ex + e.dy * ey), turn = e.w * (e.dx * ey - e.dy * ex);
                dots[e.a] += dot;
                dots[e.b] += dot;
                turns[e.a] += turn;
                turns[e.b] += turn;
            }
            for (int i = 0; i < n; i++) {
                const double size = std::hypot(dots[i], turns[i]);
                if (fixed[i] || !(size > 1e-12)) continue;
                c[i] = dots[i] / size;
                s[i] = turns[i] / size;
            }
        }
        for (int i = 0; i < n; i++) {
            x[i] = ready.loose[i] ? kLoose * net.restX[i] : 0;
            y[i] = ready.loose[i] ? kLoose * net.restY[i] : 0;
        }
        for (const Edge& e : net.edges) {
            const double cc = c[e.a] + c[e.b], ss = s[e.a] + s[e.b];
            const double bx = e.w * (cc * e.dx - ss * e.dy), by = e.w * (ss * e.dx + cc * e.dy);
            x[e.a] += bx;
            y[e.a] += by;
            x[e.b] -= bx;
            y[e.b] -= by;
        }
        for (const Hold& h : holds) for (int k = 0; k < 3; k++) {
            x[h.node[k]] += kPinWeight * h.part[k] * h.x;
            y[h.node[k]] += kPinWeight * h.part[k] * h.y;
        }
        ready.factor.solve(&x);
        ready.factor.solve(&y);
    }
    const size_t all = (size_t)(wide * (sheet.ny + 1));
    pose.x.resize(all);
    pose.y.resize(all);
    for (int j = 0; j <= sheet.ny; j++) for (int i = 0; i <= sheet.nx; i++) {
        const int k = j * wide + i, at = net.number[k];
        pose.x[k] = (float)(at < 0 ? RestX(sheet, i) : x[at]);
        pose.y[k] = (float)(at < 0 ? RestY(sheet, j) : y[at]);
        if (!std::isfinite(pose.x[k]) || !std::isfinite(pose.y[k])) return Pose();
    }
    pose.front.assign(sheet.solid.size(), 0.0f);
    for (const Pin& p : pins) {
        if (p.mode != kOverlap) continue;
        for (int j = 0; j < sheet.ny; j++) for (int i = 0; i < sheet.nx; i++) {
            if (std::hypot(RestX(sheet, i) + sheet.cellW / 2 - p.restX, RestY(sheet, j) + sheet.cellH / 2 - p.restY) <= p.extent) pose.front[(size_t)(j * sheet.nx + i)] += p.amount;
        }
    }
    for (int j = 0; j < sheet.ny; j++) for (int i = 0; i < sheet.nx; i++) {
        const int a = j * wide + i, d = a + wide + 1;
        const double far = std::hypot((pose.x[a] + pose.x[d]) / 2 - RestX(sheet, i) - sheet.cellW / 2, (pose.y[a] + pose.y[d]) / 2 - RestY(sheet, j) - sheet.cellH / 2);
        pose.front[(size_t)(j * sheet.nx + i)] += (float)(0.01 * far / (far + span));
    }
    pose.valid = true;
    return pose;
}

bool Moved(const std::vector<Pin>& pins) {
    return std::any_of(pins.begin(), pins.end(), [](const Pin& p) {
        return ((p.mode == kPosition || p.mode == kAdvanced) && std::hypot(p.x - p.restX, p.y - p.restY) >= 1e-4f) ||
               ((p.mode == kAdvanced || p.mode == kBend) && (std::fabs(p.rotation) > 1e-4f || std::fabs(p.scale - 1) > 1e-4f));
    });
}

Bins Sorted(const Sheet& sheet, const Pose& pose, int size, int slots) {
    Bins out;
    if (!pose.valid || size < 1 || slots < 1) return out;
    const int wide = sheet.nx + 1;
    float left = INFINITY, top = INFINITY, right = -INFINITY, bottom = -INFINITY;
    for (int j = 0; j < sheet.ny; j++) for (int i = 0; i < sheet.nx; i++) {
        if (!sheet.filled(i, j)) continue;
        for (int k : {j * wide + i, j * wide + i + 1, (j + 1) * wide + i, (j + 1) * wide + i + 1}) {
            left = std::min(left, pose.x[k]);
            right = std::max(right, pose.x[k]);
            top = std::min(top, pose.y[k]);
            bottom = std::max(bottom, pose.y[k]);
        }
    }
    if (!(right > left) || !(bottom > top)) return out;
    out.size = size;
    out.slots = slots;
    out.left = left;
    out.top = top;
    out.width = right - left;
    out.height = bottom - top;
    std::vector<std::vector<int>> found((size_t)(size * size));
    const double bw = out.width / size, bh = out.height / size, slack = 1e-3;
    for (int j = 0; j < sheet.ny; j++) for (int i = 0; i < sheet.nx; i++) {
        if (!sheet.filled(i, j)) continue;
        const int a = j * wide + i, cell = j * sheet.nx + i;
        for (int half = 0; half < 2; half++) {
            const int n[3] = {half ? a + wide + 1 : a, a + 1, a + wide};
            double x[3], y[3];
            for (int k = 0; k < 3; k++) {
                x[k] = (pose.x[n[k]] - left) / bw;
                y[k] = (pose.y[n[k]] - top) / bh;
            }
            const int x0 = std::clamp((int)std::floor(std::min({x[0], x[1], x[2]}) - slack), 0, size - 1), x1 = std::clamp((int)std::floor(std::max({x[0], x[1], x[2]}) + slack), 0, size - 1);
            const int y0 = std::clamp((int)std::floor(std::min({y[0], y[1], y[2]}) - slack), 0, size - 1), y1 = std::clamp((int)std::floor(std::max({y[0], y[1], y[2]}) + slack), 0, size - 1);
            for (int v = y0; v <= y1; v++) for (int u = x0; u <= x1; u++) {
                bool apart = false;
                for (int k = 0; k < 3 && !apart; k++) {
                    const double nx = y[(k + 1) % 3] - y[k], ny = x[k] - x[(k + 1) % 3];
                    const double own = nx * x[k] + ny * y[k], other = nx * x[(k + 2) % 3] + ny * y[(k + 2) % 3];
                    const double middle = nx * (u + 0.5) + ny * (v + 0.5), spread = (0.5 + slack) * (std::fabs(nx) + std::fabs(ny));
                    apart = middle + spread < std::min(own, other) || middle - spread > std::max(own, other);
                }
                std::vector<int>& bin = found[(size_t)(v * size + u)];
                if (!apart && (bin.empty() || bin.back() != cell)) bin.push_back(cell);
            }
        }
    }
    out.cells.assign((size_t)(size * size * slots), -1);
    for (size_t b = 0; b < found.size(); b++) {
        std::vector<int>& bin = found[b];
        std::stable_sort(bin.begin(), bin.end(), [&](int p, int q) { return pose.front[(size_t)p] > pose.front[(size_t)q]; });
        std::copy_n(bin.begin(), std::min((int)bin.size(), slots), out.cells.begin() + (std::ptrdiff_t)(b * (size_t)slots));
    }
    return out;
}

bool Forward(const Sheet& sheet, const Pose& pose, float restX, float restY, float* x, float* y) {
    int node[3];
    double part[3];
    if (!pose.valid || !Corners(sheet, restX, restY, node, part)) return false;
    double sx = 0, sy = 0;
    for (int k = 0; k < 3; k++) {
        sx += part[k] * pose.x[node[k]];
        sy += part[k] * pose.y[node[k]];
    }
    *x = (float)sx;
    *y = (float)sy;
    return std::isfinite(*x) && std::isfinite(*y);
}

bool Backward(const Sheet& sheet, const Pose& pose, float x, float y, float* restX, float* restY) {
    if (!pose.valid) return false;
    const int wide = sheet.nx + 1;
    bool found = false;
    float front = 0;
    for (int j = 0; j < sheet.ny; j++) for (int i = 0; i < sheet.nx; i++) {
        const size_t cell = (size_t)(j * sheet.nx + i);
        if (!sheet.solid[cell] || (found && pose.front[cell] < front)) continue;
        const int a = j * wide + i;
        for (int half = 0; half < 2; half++) {
            const int p = half ? a + wide + 1 : a, q = half ? a + wide : a + 1, r = half ? a + 1 : a + wide;
            const double ux = pose.x[q] - pose.x[p], uy = pose.y[q] - pose.y[p], vx = pose.x[r] - pose.x[p], vy = pose.y[r] - pose.y[p];
            const double det = ux * vy - uy * vx, dx = x - pose.x[p], dy = y - pose.y[p];
            if (std::fabs(det) < 1e-12) continue;
            const double u = (dx * vy - dy * vx) / det, v = (ux * dy - uy * dx) / det;
            if (u < -1e-5 || v < -1e-5 || u + v > 1 + 1e-5) continue;
            *restX = (float)(half ? RestX(sheet, i + 1) - u * sheet.cellW : RestX(sheet, i) + u * sheet.cellW);
            *restY = (float)(half ? RestY(sheet, j + 1) - v * sheet.cellH : RestY(sheet, j) + v * sheet.cellH);
            front = pose.front[cell];
            found = true;
            break;
        }
    }
    return found;
}

}
