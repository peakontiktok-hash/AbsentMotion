#include "cutout.h"

#include <algorithm>
#include <cmath>
#include <vector>
#include <cstdlib>

namespace cutout {
namespace {

constexpr int Band = 256;
constexpr int Fine = 8;
constexpr int Precision = 22;
constexpr int Channels = 7;

template <typename T>
struct Buffer {
    T *data;
    explicit Buffer(size_t count) : data(static_cast<T *>(std::malloc(std::max<size_t>(count, 1) * sizeof(T)))) {}
    ~Buffer() { std::free(data); }
    Buffer(const Buffer &) = delete;
    Buffer &operator=(const Buffer &) = delete;
    T &operator[](size_t i) { return data[i]; }
    const T &operator[](size_t i) const { return data[i]; }
};

struct Taps {
    Buffer<int> i0, i1;
    Buffer<float> f;

    Taps(int nOut, int nIn, int lo, int hi) : i0(hi - lo), i1(hi - lo), f(hi - lo) {
        if (!ok()) return;
        for (int i = lo; i < hi; i++) {
            float s = std::max((static_cast<float>(i) + .5f) * static_cast<float>(nIn) / static_cast<float>(nOut) - .5f, 0.f);
            int a = std::min(static_cast<int>(s), nIn - 1);
            i0[i - lo] = a;
            i1[i - lo] = std::min(a + 1, nIn - 1);
            f[i - lo] = s - static_cast<float>(a);
        }
    }

    bool ok() const { return i0.data && i1.data && f.data; }
};

inline float mix(float a00, float a01, float a10, float a11, float fx, float fy) {
    return (a00 * (1 - fx) + a01 * fx) * (1 - fy) + (a10 * (1 - fx) + a11 * fx) * fy;
}

inline uint8_t byte(float v) { return static_cast<uint8_t>(std::clamp(std::nearbyint(v * 255.f), 0.f, 255.f)); }

struct Weights {
    Buffer<int> start, count, k;
    int span;
    bool ready = false;

    Weights(int in, int out) : start(out), count(out), k(static_cast<size_t>(out) * (static_cast<int>(std::ceil(0.5 * std::max(static_cast<double>(in) / out, 1.0))) * 2 + 1)),
                               span(static_cast<int>(std::ceil(0.5 * std::max(static_cast<double>(in) / out, 1.0))) * 2 + 1) {
        if (!start.data || !count.data || !k.data) return;
        double scale = static_cast<double>(in) / out, filter = std::max(scale, 1.0), support = 0.5 * filter;
        Buffer<double> w(span);
        if (!w.data) return;
        for (int o = 0; o < out; o++) {
            double center = (o + 0.5) * scale, sum = 0;
            int lo = std::max(static_cast<int>(center - support + 0.5), 0);
            int n = std::min(static_cast<int>(center + support + 0.5), in) - lo;
            n = std::clamp(n, 0, span);
            for (int x = 0; x < n; x++) {
                double t = (x + lo - center + 0.5) / filter;
                w[x] = t > -0.5 && t <= 0.5 ? 1.0 : 0.0;
                sum += w[x];
            }
            start[o] = lo;
            count[o] = n;
            for (int x = 0; x < n; x++) k[static_cast<size_t>(o) * span + x] = static_cast<int>(0.5 + (sum != 0 ? w[x] / sum : w[x]) * (1 << Precision));
        }
        ready = true;
    }

    bool ok() const { return ready; }

    uint8_t apply(int o, const uint8_t *src, size_t step) const {
        int64_t s = 1 << (Precision - 1);
        const int *weights = k.data + static_cast<size_t>(o) * span;
        const uint8_t *p = src + start[o] * step;
        for (int x = 0; x < count[o]; x++) s += static_cast<int64_t>(p[x * step]) * weights[x];
        return static_cast<uint8_t>(std::clamp<int64_t>(s >> Precision, 0, 255));
    }
};

bool shrink(const uint8_t *rgba, size_t stride, int width, int height, int w, int h, float *out) {
    Weights across(width, w), down(height, h);
    Buffer<uint8_t> rows(static_cast<size_t>(height) * w * 3);
    if (!across.ok() || !down.ok() || !rows.data) return false;
    for (int y = 0; y < height; y++) {
        const uint8_t *row = rgba + y * stride;
        uint8_t *dst = rows.data + static_cast<size_t>(y) * w * 3;
        for (int x = 0; x < w; x++)
            for (int c = 0; c < 3; c++) dst[x * 3 + c] = across.apply(x, row + c, 4);
    }
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w * 3; x++) out[static_cast<size_t>(y) * w * 3 + x] = static_cast<float>(down.apply(y, rows.data + x, static_cast<size_t>(w) * 3)) / 255.f;
    return true;
}

bool box(const float *src, float *dst, int h, int w, int ch, int r) {
    const size_t line = static_cast<size_t>(w) * ch;
    Buffer<float> tmp(static_cast<size_t>(h) * line);
    Buffer<double> acc(std::max(line, static_cast<size_t>(ch)));
    if (!tmp.data || !acc.data) return false;
    const double size = 2 * r + 1;
    for (size_t j = 0; j < line; j++) acc[j] = 0;
    for (int k = -r; k <= r; k++) {
        const float *row = src + std::clamp(k, 0, h - 1) * line;
        for (size_t j = 0; j < line; j++) acc[j] += row[j];
    }
    for (int y = 0; y < h; y++) {
        float *out = tmp.data + y * line;
        const float *in = src + std::clamp(y + r + 1, 0, h - 1) * line;
        const float *gone = src + std::clamp(y - r, 0, h - 1) * line;
        for (size_t j = 0; j < line; j++) {
            out[j] = static_cast<float>(acc[j] / size);
            acc[j] += static_cast<double>(in[j]) - gone[j];
        }
    }
    for (int y = 0; y < h; y++) {
        const float *row = tmp.data + y * line;
        float *out = dst + y * line;
        for (int c = 0; c < ch; c++) {
            double s = 0;
            for (int k = -r; k <= r; k++) s += row[std::clamp(k, 0, w - 1) * ch + c];
            for (int x = 0; x < w; x++) {
                out[x * ch + c] = static_cast<float>(s / size);
                s += static_cast<double>(row[std::clamp(x + r + 1, 0, w - 1) * ch + c]) - row[std::clamp(x - r, 0, w - 1) * ch + c];
            }
        }
    }
    return true;
}

bool lowFuse(const float *image, const float *alpha, int w, int h, float *fore, float *back) {
    const size_t count = static_cast<size_t>(w) * h;
    Buffer<float> packed(count * Channels), boxed(count * Channels);
    if (!packed.data || !boxed.data) return false;
    for (size_t i = 0; i < count; i++) {
        float a = alpha[i];
        float *p = packed.data + i * Channels;
        p[0] = a;
        for (int c = 0; c < 3; c++) {
            p[1 + c] = image[i * 3 + c] * a;
            p[4 + c] = image[i * 3 + c] * (1 - a);
        }
    }
    if (!box(packed.data, boxed.data, h, w, Channels, std::max(2, static_cast<int>(90.0 * w / 1024)))) return false;
    for (size_t i = 0; i < count; i++) {
        const float *s = boxed.data + i * Channels;
        float a = alpha[i];
        for (int c = 0; c < 3; c++) {
            float f = s[1 + c] / (s[0] + 1e-5f);
            float b = s[4 + c] / ((1 - s[0]) + 1e-5f);
            float e = image[i * 3 + c] - a * f - (1 - a) * b;
            fore[i * 3 + c] = std::clamp(f + a * e, 0.f, 1.f);
            back[i * 3 + c] = std::clamp(b + (1 - a) * e, 0.f, 1.f);
        }
    }
    return true;
}

inline bool edge(float a) { return a > .004f && a < .996f; }

}

Letterbox letterbox(int width, int height, int size) {
    double scale = std::min(static_cast<double>(size) / width, static_cast<double>(size) / height);
    int w = std::max(1, static_cast<int>(width * scale + .5));
    int h = std::max(1, static_cast<int>(height * scale + .5));
    return {(size - w) / 2, (size - h) / 2, w, h};
}

void unpremultiply(uint8_t *rgba, size_t stride, int width, int height) {
    for (int y = 0; y < height; y++) {
        uint8_t *p = rgba + y * stride;
        for (int x = 0; x < width; x++, p += 4) {
            int a = p[3];
            if (a == 255) continue;
            for (int c = 0; c < 3; c++) p[c] = a == 0 ? 0 : static_cast<uint8_t>(std::min(255, (p[c] * 255 + a / 2) / a));
        }
    }
}

bool netInput(const uint8_t *rgba, size_t stride, int width, int height, int size, const Letterbox &box, float *planes) {
    const size_t plane = static_cast<size_t>(size) * size;
    std::fill(planes, planes + 3 * plane, .5f);
    Taps ys(box.height, height, 0, box.height), xs(box.width, width, 0, box.width);
    if (!ys.ok() || !xs.ok()) return false;
    for (int y = 0; y < box.height; y++) {
        const uint8_t *r0 = rgba + ys.i0[y] * stride, *r1 = rgba + ys.i1[y] * stride;
        float fy = ys.f[y];
        size_t at = static_cast<size_t>(box.top + y) * size + box.left;
        for (int x = 0; x < box.width; x++) {
            int c0 = xs.i0[x] * 4, c1 = xs.i1[x] * 4;
            float fx = xs.f[x];
            for (int c = 0; c < 3; c++)
                planes[c * plane + at + x] = mix(r0[c0 + c] / 255.f, r0[c1 + c] / 255.f, r1[c0 + c] / 255.f, r1[c1 + c] / 255.f, fx, fy);
        }
    }
    return true;
}

void clean(float *alpha, int w, int h) {
    const size_t n = static_cast<size_t>(w) * h;
    const int reach = std::max(2, static_cast<int>(std::lround(8.0 * std::max(w, h) / 1024.0)));
    const int inner = std::max(1, reach / 2);
    const size_t small = std::max<size_t>(16, static_cast<size_t>(n * 0.0003));
    constexpr float Ceil = .12f, Core = .6f, Faint = .3f;
    Buffer<int> label(n), queue(n);
    Buffer<uint8_t> alive(n), dist(n), grown(n);
    if (!label.data || !queue.data || !alive.data || !dist.data || !grown.data) return;
    std::fill(label.data, label.data + n, -1);
    std::fill(alive.data, alive.data + n, 0);
    int found = 0;
    for (size_t seed = 0; seed < n; seed++) {
        if (alpha[seed] < Ceil || label[seed] >= 0) continue;
        size_t head = 0, tail = 0, area = 0, core = 0;
        float peak = 0;
        queue[tail++] = static_cast<int>(seed);
        label[seed] = 0;
        while (head < tail) {
            const int at = queue[head++];
            area++;
            if (alpha[at] >= Core) core++;
            peak = std::max(peak, alpha[at]);
            const int x = at % w, y = at / w;
            const int next[4] = {x > 0 ? at - 1 : -1, x + 1 < w ? at + 1 : -1, y > 0 ? at - w : -1, y + 1 < h ? at + w : -1};
            for (int to : next)
                if (to >= 0 && label[to] < 0 && alpha[to] >= Ceil) {
                    label[to] = 0;
                    queue[tail++] = to;
                }
        }
        const bool keep = core >= small || (peak >= Faint && area >= small * 8);
        if (keep) found++;
        for (size_t i = 0; i < tail; i++) alive[queue[i]] = keep ? 1 : 2;
    }
    if (found == 0) return;
    const uint8_t far = static_cast<uint8_t>(std::min(255, reach + 1));
    for (size_t i = 0; i < n; i++) dist[i] = alive[i] == 1 ? 0 : far;
    for (int y = 0; y < h; y++) {
        const size_t row = static_cast<size_t>(y) * w;
        for (int x = 0; x < w; x++) {
            uint8_t best = far;
            const int lo = std::max(0, x - reach), hi = std::min(w - 1, x + reach);
            for (int k = lo; k <= hi; k++)
                if (dist[row + k] == 0) best = std::min(best, static_cast<uint8_t>(std::abs(k - x)));
            grown[row + x] = best;
        }
    }
    for (int x = 0; x < w; x++) {
        for (int y = 0; y < h; y++) {
            uint8_t best = far;
            const int lo = std::max(0, y - reach), hi = std::min(h - 1, y + reach);
            for (int k = lo; k <= hi; k++) {
                const uint8_t d = grown[static_cast<size_t>(k) * w + x];
                if (d < far) best = std::min(best, std::max(d, static_cast<uint8_t>(std::abs(k - y))));
            }
            dist[static_cast<size_t>(y) * w + x] = best;
        }
    }
    for (size_t i = 0; i < n; i++) {
        if (alive[i] == 2) {
            alpha[i] = 0;
        } else if (alpha[i] < Ceil) {
            if (dist[i] >= reach) {
                alpha[i] = 0;
            } else if (dist[i] > inner) {
                const float t = static_cast<float>(reach - dist[i]) / static_cast<float>(reach - inner);
                alpha[i] *= t * t * (3 - 2 * t);
            }
        }
    }
}

int refine(uint8_t *rgba, size_t stride, int width, int height, const float *alpha, int w, int h, const std::atomic<bool> &cancel, const uint8_t *full) {
    const size_t low = static_cast<size_t>(w) * h;
    Buffer<float> fore(low * 3), back(low * 3), al(static_cast<size_t>(Band + 2 * Fine) * width);
    Taps cols(width, w, 0, width);
    if (!fore.data || !back.data || !al.data || !cols.ok()) return -2;
    {
        Buffer<float> image(low * 3);
        if (!image.data || !shrink(rgba, stride, width, height, w, h, image.data) || !lowFuse(image.data, alpha, w, h, fore.data, back.data)) return -2;
    }
    if (cancel) return 1;
    for (int y0 = 0; y0 < height; y0 += Band) {
        if (cancel) return 1;
        int y1 = std::min(height, y0 + Band), ya = std::max(0, y0 - Fine), yb = std::min(height, y1 + Fine), n = yb - ya;
        Taps rows(height, h, ya, yb);
        if (!rows.ok()) return -2;
        for (int r = 0; r < n; r++) {
            const float *a0 = alpha + static_cast<size_t>(rows.i0[r]) * w, *a1 = alpha + static_cast<size_t>(rows.i1[r]) * w;
            float fy = rows.f[r];
            float *out = al.data + static_cast<size_t>(r) * width;
            const uint8_t *exact = full ? full + static_cast<size_t>(ya + r) * width : nullptr;
            for (int x = 0; x < width; x++) {
                if (exact) {
                    out[x] = static_cast<float>(exact[x]) / 255.f;
                    continue;
                }
                float v = mix(a0[cols.i0[x]], a0[cols.i1[x]], a1[cols.i0[x]], a1[cols.i1[x]], cols.f[x], fy);
                out[x] = v > .999f ? 1.f : v < .001f ? 0.f : v;
            }
        }
        int ex0 = width, ex1 = -1;
        for (int y = y0; y < y1; y++) {
            const float *row = al.data + static_cast<size_t>(y - ya) * width;
            for (int x = 0; x < width; x++)
                if (edge(row[x])) {
                    ex0 = std::min(ex0, x);
                    ex1 = std::max(ex1, x);
                }
        }
        if (ex1 >= 0) {
            int c0 = std::max(0, ex0 - Fine), c1 = std::min(width - 1, ex1 + Fine), span = ex1 - ex0 + 1, wide = c1 - c0 + 1;
            Buffer<float> sums(static_cast<size_t>(Channels) * n * span), prod(static_cast<size_t>(Channels) * wide);
            if (!sums.data || !prod.data) return -2;
            for (int r = 0; r < n; r++) {
                const float *f0 = fore.data + static_cast<size_t>(rows.i0[r]) * w * 3, *f1 = fore.data + static_cast<size_t>(rows.i1[r]) * w * 3;
                const float *b0 = back.data + static_cast<size_t>(rows.i0[r]) * w * 3, *b1 = back.data + static_cast<size_t>(rows.i1[r]) * w * 3;
                const float *arow = al.data + static_cast<size_t>(r) * width;
                float fy = rows.f[r];
                for (int x = c0; x <= c1; x++) {
                    float a = arow[x];
                    int i0 = cols.i0[x] * 3, i1 = cols.i1[x] * 3;
                    float fx = cols.f[x];
                    prod[x - c0] = a;
                    for (int c = 0; c < 3; c++) {
                        prod[static_cast<size_t>(1 + c) * wide + x - c0] = mix(f0[i0 + c], f0[i1 + c], f1[i0 + c], f1[i1 + c], fx, fy) * a;
                        prod[static_cast<size_t>(4 + c) * wide + x - c0] = mix(b0[i0 + c], b0[i1 + c], b1[i0 + c], b1[i1 + c], fx, fy) * (1 - a);
                    }
                }
                for (int ch = 0; ch < Channels; ch++) {
                    const float *p = prod.data + static_cast<size_t>(ch) * wide;
                    float *out = sums.data + (static_cast<size_t>(ch) * n + r) * span;
                    double s = 0;
                    for (int k = -Fine; k <= Fine; k++) s += p[std::clamp(ex0 + k, 0, width - 1) - c0];
                    for (int x = ex0; x <= ex1; x++) {
                        out[x - ex0] = static_cast<float>(s / (2 * Fine + 1));
                        s += static_cast<double>(p[std::clamp(x + Fine + 1, 0, c1) - c0]) - p[std::clamp(x - Fine, 0, width - 1) - c0];
                    }
                }
            }
            for (int y = y0; y < y1; y++) {
                const float *arow = al.data + static_cast<size_t>(y - ya) * width;
                uint8_t *px = rgba + y * stride;
                for (int x = ex0; x <= ex1; x++) {
                    float a = arow[x];
                    if (!edge(a)) continue;
                    float s[Channels];
                    for (int ch = 0; ch < Channels; ch++) {
                        double t = 0;
                        for (int k = -Fine; k <= Fine; k++) t += sums[(static_cast<size_t>(ch) * n + std::clamp(y + k, 0, height - 1) - ya) * span + x - ex0];
                        s[ch] = static_cast<float>(t / (2 * Fine + 1));
                    }
                    uint8_t *p = px + x * 4;
                    for (int c = 0; c < 3; c++) {
                        float f = s[1 + c] / (s[0] + 1e-5f);
                        float b = s[4 + c] / ((1 - s[0]) + 1e-5f);
                        float e = static_cast<float>(p[c]) / 255.f - a * f - (1 - a) * b;
                        p[c] = byte(std::clamp(f + a * e, 0.f, 1.f));
                    }
                }
            }
        }
        for (int y = y0; y < y1; y++) {
            const float *arow = al.data + static_cast<size_t>(y - ya) * width;
            uint8_t *p = rgba + y * stride + 3;
            for (int x = 0; x < width; x++, p += 4) {
                int a = byte(arow[x]);
                *p = static_cast<uint8_t>(*p == 255 ? a : (a * *p + 127) / 255);
            }
        }
    }
    return 0;
}

namespace {

struct Crop {
    int x, y, width, height;
};

bool subject(const float *alpha, int w, int h, int width, int height, Crop &crop) {
    int x0 = w, y0 = h, x1 = -1, y1 = -1;
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++)
            if (alpha[static_cast<size_t>(y) * w + x] > .5f) {
                x0 = std::min(x0, x);
                x1 = std::max(x1, x);
                y0 = std::min(y0, y);
                y1 = std::max(y1, y);
            }
    if (x1 - x0 < 3 || y1 - y0 < 3) return false;
    const double sx = static_cast<double>(width) / w, sy = static_cast<double>(height) / h;
    const double margin = std::max((x1 - x0 + 1) * sx, (y1 - y0 + 1) * sy) * .12 + 8;
    const int left = std::max(0, static_cast<int>(x0 * sx - margin)), top = std::max(0, static_cast<int>(y0 * sy - margin));
    const int right = std::min(width, static_cast<int>(std::ceil((x1 + 1) * sx + margin))), bottom = std::min(height, static_cast<int>(std::ceil((y1 + 1) * sy + margin)));
    crop = {left, top, right - left, bottom - top};
    return crop.width >= 16 && crop.height >= 16;
}

void spread(const float *src, float *dst, int w, int h, int r, bool most, float *line) {
    const auto pick = [most](float a, float b) { return most ? std::max(a, b) : std::min(a, b); };
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) {
            float v = src[static_cast<size_t>(y) * w + x];
            for (int k = std::max(0, x - r); k <= std::min(w - 1, x + r); k++) v = pick(v, src[static_cast<size_t>(y) * w + k]);
            dst[static_cast<size_t>(y) * w + x] = v;
        }
    for (int x = 0; x < w; x++) {
        for (int y = 0; y < h; y++) line[y] = dst[static_cast<size_t>(y) * w + x];
        for (int y = 0; y < h; y++) {
            float v = line[y];
            for (int k = std::max(0, y - r); k <= std::min(h - 1, y + r); k++) v = pick(v, line[k]);
            dst[static_cast<size_t>(y) * w + x] = v;
        }
    }
}

bool guide(const float *image, const float *alpha, int w, int h, int r, float *out) {
    constexpr int Terms = 13;
    const size_t n = static_cast<size_t>(w) * h;
    Buffer<float> packed(n * Terms), mean(n * Terms), line(n * 4), smooth(n * 4);
    if (!packed.data || !mean.data || !line.data || !smooth.data) return false;
    for (size_t i = 0; i < n; i++) {
        const float *c = image + i * 3;
        float *p = packed.data + i * Terms;
        p[0] = c[0], p[1] = c[1], p[2] = c[2], p[3] = alpha[i];
        p[4] = c[0] * alpha[i], p[5] = c[1] * alpha[i], p[6] = c[2] * alpha[i];
        p[7] = c[0] * c[0], p[8] = c[0] * c[1], p[9] = c[0] * c[2], p[10] = c[1] * c[1], p[11] = c[1] * c[2], p[12] = c[2] * c[2];
    }
    if (!box(packed.data, mean.data, h, w, Terms, r)) return false;
    for (size_t i = 0; i < n; i++) {
        const float *m = mean.data + i * Terms;
        constexpr double Steady = 1e-4;
        const double a = m[7] - static_cast<double>(m[0]) * m[0] + Steady, b = m[8] - static_cast<double>(m[0]) * m[1], c = m[9] - static_cast<double>(m[0]) * m[2];
        const double d = m[10] - static_cast<double>(m[1]) * m[1] + Steady, e = m[11] - static_cast<double>(m[1]) * m[2], f = m[12] - static_cast<double>(m[2]) * m[2] + Steady;
        const double vx = m[4] - static_cast<double>(m[0]) * m[3], vy = m[5] - static_cast<double>(m[1]) * m[3], vz = m[6] - static_cast<double>(m[2]) * m[3];
        const double A = d * f - e * e, B = c * e - b * f, C = b * e - c * d, det = a * A + b * B + c * C;
        float *l = line.data + i * 4;
        if (std::abs(det) < 1e-14) {
            l[0] = l[1] = l[2] = 0;
            l[3] = m[3];
            continue;
        }
        const double kx = (A * vx + B * vy + C * vz) / det, ky = (B * vx + (a * f - c * c) * vy + (b * c - a * e) * vz) / det, kz = (C * vx + (b * c - a * e) * vy + (a * d - b * b) * vz) / det;
        l[0] = static_cast<float>(kx), l[1] = static_cast<float>(ky), l[2] = static_cast<float>(kz);
        l[3] = static_cast<float>(m[3] - kx * m[0] - ky * m[1] - kz * m[2]);
    }
    if (!box(line.data, smooth.data, h, w, 4, r)) return false;
    for (size_t i = 0; i < n; i++) {
        const float *l = smooth.data + i * 4, *c = image + i * 3;
        out[i] = std::clamp(l[0] * c[0] + l[1] * c[1] + l[2] * c[2] + l[3], 0.f, 1.f);
    }
    return true;
}

int strands(const uint8_t *rgba, size_t stride, int width, int height, uint8_t *full, const std::atomic<bool> &cancel) {
    constexpr int Tile = 224;
    const int r = std::clamp(static_cast<int>(std::lround(3.0 * std::min(width, height) / 540.0)), 2, 24), margin = 2 * r + 2, side = Tile + 2 * margin;
    const size_t room = static_cast<size_t>(side) * side;
    Buffer<uint8_t> above(static_cast<size_t>(width) * margin), rows(static_cast<size_t>(width) * (Tile + 2 * margin));
    Buffer<float> image(room * 3), alpha(room), low(room), high(room), exact(room), line(side);
    if (!above.data || !rows.data || !image.data || !alpha.data || !low.data || !high.data || !exact.data || !line.data) return -2;
    for (int y0 = 0; y0 < height; y0 += Tile) {
        const int y1 = std::min(height, y0 + Tile), ya = std::max(0, y0 - margin), yb = std::min(height, y1 + margin);
        for (int y = ya; y < yb; y++) {
            const uint8_t *from = y < y0 ? above.data + static_cast<size_t>(y - (y0 - margin)) * width : full + static_cast<size_t>(y) * width;
            std::copy(from, from + width, rows.data + static_cast<size_t>(y - ya) * width);
        }
        for (int k = 0; k < margin; k++) {
            const int y = y1 - margin + k;
            if (y >= ya) std::copy(rows.data + static_cast<size_t>(y - ya) * width, rows.data + static_cast<size_t>(y - ya + 1) * width, above.data + static_cast<size_t>(k) * width);
        }
        for (int x0 = 0; x0 < width; x0 += Tile) {
            if (cancel) return 1;
            const int x1 = std::min(width, x0 + Tile), xa = std::max(0, x0 - margin), xb = std::min(width, x1 + margin), w = xb - xa, h = yb - ya;
            bool mixed = false;
            for (int y = 0; y < h && !mixed; y++)
                for (int x = 0; x < w && !mixed; x++) mixed = std::abs(rows[static_cast<size_t>(y) * width + xa + x] - rows[static_cast<size_t>(0) + xa]) > 24;
            if (!mixed) continue;
            for (int y = 0; y < h; y++) {
                const uint8_t *px = rgba + static_cast<size_t>(ya + y) * stride + static_cast<size_t>(xa) * 4;
                for (int x = 0; x < w; x++) {
                    const size_t i = static_cast<size_t>(y) * w + x;
                    alpha[i] = static_cast<float>(rows[static_cast<size_t>(y) * width + xa + x]) / 255.f;
                    for (int c = 0; c < 3; c++) image[i * 3 + c] = static_cast<float>(px[x * 4 + c]) / 255.f;
                }
            }
            spread(alpha.data, low.data, w, h, r, false, line.data);
            spread(alpha.data, high.data, w, h, r, true, line.data);
            if (!guide(image.data, alpha.data, w, h, r, exact.data)) return -2;
            for (int y = y0; y < y1; y++)
                for (int x = x0; x < x1; x++) {
                    const size_t i = static_cast<size_t>(y - ya) * w + (x - xa);
                    const float t = std::clamp((high[i] - low[i] - .3f) * 3, 0.f, 1.f);
                    const float sharp = std::clamp((exact[i] - .06f) / .88f, 0.f, 1.f);
                    full[static_cast<size_t>(y) * width + x] = byte(alpha[i] * (1 - t) + sharp * t);
                }
        }
    }
    return 0;
}

}

void mirror(float *plane, int size) {
    for (int y = 0; y < size; y++) std::reverse(plane + static_cast<size_t>(y) * size, plane + static_cast<size_t>(y + 1) * size);
}

bool spread(const float *from, float *to, int w, int h, int reach) {
    Buffer<float> across(static_cast<size_t>(w) * h);
    if (!across.data) return false;
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) {
            float most = 0;
            for (int i = std::max(0, x - reach); i <= std::min(w - 1, x + reach); i++) most = std::max(most, from[static_cast<size_t>(y) * w + i]);
            across[static_cast<size_t>(y) * w + x] = most;
        }
    std::fill(to, to + static_cast<size_t>(w) * h, 0.f);
    for (int y = 0; y < h; y++)
        for (int j = std::max(0, y - reach); j <= std::min(h - 1, y + reach); j++)
            for (int x = 0; x < w; x++) {
                float &most = to[static_cast<size_t>(y) * w + x];
                most = std::max(most, across[static_cast<size_t>(j) * w + x]);
            }
    return true;
}

bool firm(uint8_t *full, int width, int height) {
    const int step = std::max(1, static_cast<int>(std::ceil(std::max(width, height) / 640.0)));
    const int w = (width + step - 1) / step, h = (height + step - 1) / step;
    const size_t n = static_cast<size_t>(w) * h;
    Buffer<float> small(n), keep(n), solid(n);
    Buffer<int> part(n), queue(n), away(n);
    if (!small.data || !keep.data || !solid.data || !part.data || !queue.data || !away.data) return false;
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) {
            int sum = 0, count = 0;
            for (int v = y * step; v < std::min(height, (y + 1) * step); v++)
                for (int u = x * step; u < std::min(width, (x + 1) * step); u++) sum += full[static_cast<size_t>(v) * width + u], count++;
            small[static_cast<size_t>(y) * w + x] = static_cast<float>(sum) / static_cast<float>(count * 255);
        }
    struct Patch { size_t from, size; double sum; bool edge; };
    const auto patches = [&](auto &&inside) {
        std::vector<Patch> found;
        std::fill(part.data, part.data + n, -1);
        size_t tail = 0;
        for (size_t seed = 0; seed < n; seed++) {
            if (part[seed] >= 0 || !inside(small[seed])) continue;
            const size_t from = tail;
            Patch patch{from, 0, 0, false};
            queue[tail++] = static_cast<int>(seed);
            part[seed] = static_cast<int>(found.size());
            for (size_t head = from; head < tail; head++) {
                const int at = queue[head], x = at % w, y = at / w;
                patch.sum += small[at];
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) patch.edge = true;
                const int next[4] = {x > 0 ? at - 1 : -1, x + 1 < w ? at + 1 : -1, y > 0 ? at - w : -1, y + 1 < h ? at + w : -1};
                for (int to : next)
                    if (to >= 0 && part[to] < 0 && inside(small[to])) part[to] = static_cast<int>(found.size()), queue[tail++] = to;
            }
            patch.size = tail - from;
            found.push_back(patch);
        }
        return found;
    };
    constexpr float Middle = .55f;
    const std::vector<Patch> bodies = patches([&](float v) { return v >= Middle; });
    size_t most = 0;
    for (const Patch &p : bodies) if (p.sum / p.size > .8) most = std::max(most, p.size);
    if (most < n / 2000) return true;
    const auto distances = [&](auto &&from) {
        size_t tail = 0;
        for (size_t i = 0; i < n; i++) {
            away[i] = from(i) ? 0 : 1 << 20;
            if (away[i] == 0) queue[tail++] = static_cast<int>(i);
        }
        for (size_t head = 0; head < tail; head++) {
            const int at = queue[head], x = at % w, y = at / w;
            const int next[4] = {x > 0 ? at - 1 : -1, x + 1 < w ? at + 1 : -1, y > 0 ? at - w : -1, y + 1 < h ? at + w : -1};
            for (int to : next)
                if (to >= 0 && away[to] > away[at] + 1) away[to] = away[at] + 1, queue[tail++] = to;
        }
    };
    std::vector<uint8_t> stays(bodies.size());
    for (size_t i = 0; i < bodies.size(); i++) stays[i] = bodies[i].sum / bodies[i].size > .78 && bodies[i].size * 25 >= most;
    std::vector<uint8_t> body(n);
    for (size_t i = 0; i < n; i++) body[i] = part[i] >= 0 && stays[part[i]];
    const int reach = std::max(4, static_cast<int>(std::lround(std::sqrt(static_cast<double>(most)) * .05)));
    distances([&](size_t i) { return body[i] != 0; });
    for (size_t i = 0; i < n; i++) {
        const float t = std::clamp(1.6f - 1.6f * static_cast<float>(away[i]) / static_cast<float>(reach), 0.f, 1.f);
        keep[i] = t * t * (3 - 2 * t);
    }
    const std::vector<Patch> gaps = patches([&](float v) { return v < Middle; });
    for (size_t i = 0; i < n; i++) solid[i] = 0;
    for (size_t i = 0; i < n; i++) {
        if (part[i] < 0) continue;
        const Patch &p = gaps[part[i]];
        if (!p.edge && p.size * 12 < most && (p.sum / p.size > .22 || p.size * 1500 < most)) solid[i] = 1, body[i] = 1;
    }
    distances([&](size_t i) { return body[i] == 0; });
    const int skin = std::max(2, reach / 4);
    for (size_t i = 0; i < n; i++) solid[i] = std::max(solid[i], std::clamp(static_cast<float>(away[i] - 1) / static_cast<float>(skin), 0.f, 1.f));
    Taps rows(height, h, 0, height), cols(width, w, 0, width);
    if (!rows.ok() || !cols.ok()) return false;
    for (int y = 0; y < height; y++) {
        const float *k0 = keep.data + static_cast<size_t>(rows.i0[y]) * w, *k1 = keep.data + static_cast<size_t>(rows.i1[y]) * w;
        const float *s0 = solid.data + static_cast<size_t>(rows.i0[y]) * w, *s1 = solid.data + static_cast<size_t>(rows.i1[y]) * w;
        uint8_t *out = full + static_cast<size_t>(y) * width;
        for (int x = 0; x < width; x++) {
            const float v = std::clamp((static_cast<float>(out[x]) / 255.f - .14f) / .7f, 0.f, 1.f);
            const float held = v * mix(k0[cols.i0[x]], k0[cols.i1[x]], k1[cols.i0[x]], k1[cols.i1[x]], cols.f[x], rows.f[y]);
            out[x] = byte(std::max(held, mix(s0[cols.i0[x]], s0[cols.i1[x]], s1[cols.i0[x]], s1[cols.i1[x]], cols.f[x], rows.f[y])));
        }
    }
    return true;
}

int closeUp(const uint8_t *rgba, size_t stride, int width, int height, int size, float *alpha, int w, int h, uint8_t *full, const Pass &pass, const std::atomic<bool> &cancel) {
    Crop crop{0, 0, width, height};
    const bool found = subject(alpha, w, h, width, height, crop);
    const Letterbox fit = letterbox(crop.width, crop.height, size);
    const size_t near = static_cast<size_t>(fit.width) * fit.height;
    Buffer<float> close(found ? near : 1), turned(found ? near : 1), around(static_cast<size_t>(w) * h);
    if (!close.data || !turned.data || !around.data) return -2;
    float weight = 0;
    if (found) {
        const uint8_t *part = rgba + static_cast<size_t>(crop.y) * stride + static_cast<size_t>(crop.x) * 4;
        int code = pass(part, stride, crop.width, crop.height, false, close.data);
        if (code == 0) code = pass(part, stride, crop.width, crop.height, true, turned.data);
        if (code != 0) return code;
        for (size_t i = 0; i < near; i++) close[i] = (close[i] + turned[i]) / 2;
        clean(close.data, fit.width, fit.height);
        const float gain = static_cast<float>(std::max(width, height)) / static_cast<float>(std::max(crop.width, crop.height));
        weight = std::clamp((gain - 1) / 1.2f, .34f, 1.f);
        const float across = static_cast<float>(w) / width, down = static_cast<float>(h) / height;
        const int reach = std::max(3, static_cast<int>(std::max(crop.width * across, crop.height * down) * .05f));
        if (!spread(alpha, around.data, w, h, reach)) return -2;
        double stray = 0;
        size_t empty = 0;
        for (int y = 0; y < fit.height; y++) {
            const int ay = std::min(h - 1, static_cast<int>((crop.y + (y + .5f) * crop.height / fit.height) * down));
            for (int x = 0; x < fit.width; x++) {
                const int ax = std::min(w - 1, static_cast<int>((crop.x + (x + .5f) * crop.width / fit.width) * across));
                if (around[static_cast<size_t>(ay) * w + ax] > .05f) continue;
                stray += close[static_cast<size_t>(y) * fit.width + x];
                empty++;
            }
        }
        if (empty > near / 50) weight *= std::clamp(1.5f - static_cast<float>(stray / empty) / .04f, 0.f, 1.f);
    }
    if (cancel) return 1;
    Taps rows(height, h, 0, height), cols(width, w, 0, width), nearRows(crop.height, fit.height, 0, crop.height), nearCols(crop.width, fit.width, 0, crop.width);
    if (!rows.ok() || !cols.ok() || !nearRows.ok() || !nearCols.ok()) return -2;
    for (int y = 0; y < height; y++) {
        const float *a0 = alpha + static_cast<size_t>(rows.i0[y]) * w, *a1 = alpha + static_cast<size_t>(rows.i1[y]) * w;
        uint8_t *out = full + static_cast<size_t>(y) * width;
        const int cy = y - crop.y;
        const bool inside = found && cy >= 0 && cy < crop.height;
        for (int x = 0; x < width; x++) {
            float v = mix(a0[cols.i0[x]], a0[cols.i1[x]], a1[cols.i0[x]], a1[cols.i1[x]], cols.f[x], rows.f[y]);
            const int cx = x - crop.x;
            if (inside && cx >= 0 && cx < crop.width) {
                const float *b0 = close.data + static_cast<size_t>(nearRows.i0[cy]) * fit.width, *b1 = close.data + static_cast<size_t>(nearRows.i1[cy]) * fit.width;
                const float *c0 = around.data + static_cast<size_t>(rows.i0[y]) * w, *c1 = around.data + static_cast<size_t>(rows.i1[y]) * w;
                const float allowed = std::clamp(mix(c0[cols.i0[x]], c0[cols.i1[x]], c1[cols.i0[x]], c1[cols.i1[x]], cols.f[x], rows.f[y]) * 4, 0.f, 1.f);
                const float finer = mix(b0[nearCols.i0[cx]], b0[nearCols.i1[cx]], b1[nearCols.i0[cx]], b1[nearCols.i1[cx]], nearCols.f[cx], nearRows.f[cy]);
                v += (std::min(finer, std::max(v, allowed)) - v) * weight;
            }
            out[x] = byte(v > .985f ? 1.f : v < .012f ? 0.f : v);
        }
    }
    if (!firm(full, width, height)) return -2;
    const int code = strands(rgba, stride, width, height, full, cancel);
    if (code != 0) return code;
    for (int y = 0; y < h; y++)
        for (int x = 0; x < w; x++) {
            const int fx = std::min(width - 1, static_cast<int>((x + .5) * width / w)), fy = std::min(height - 1, static_cast<int>((y + .5) * height / h));
            alpha[static_cast<size_t>(y) * w + x] = static_cast<float>(full[static_cast<size_t>(fy) * width + fx]) / 255.f;
        }
    return 0;
}

}
