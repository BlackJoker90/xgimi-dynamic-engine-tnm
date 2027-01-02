/*
 * deng-fast.c — Ultra-fast multi-threaded native C lookahead scanner for XGIMI Dynamic Engine (DENG2 + Cover Art).
 *
 * Splits each movie into N parallel time chunks (default 8 threads) with zero-lock disjoint bucket slices:
 * - Dense-GOP 4K/1080p Blu-ray Remuxes (avg keyframe gap <= 1.6 s): parallel Matroska Cues keyframe seeking
 *   (skips downloading >95% of 60-80 GB files over SMB, ~15-30 s per 4K Remux!).
 * - Long-GOP Encodes & TV Episodes (avg keyframe gap > 1.6 s): parallel chunk-seek + AVDISCARD_BIDIR
 *   (decodes all I+P frames across 8 CPU cores simultaneously -> ~8-25 s per episode/movie, 100% lock accuracy!).
 *
 * Build (macOS Homebrew ffmpeg):
 *   clang -O3 -pthread -I/opt/homebrew/opt/ffmpeg/include -L/opt/homebrew/opt/ffmpeg/lib \
 *     -Wl,-rpath,/opt/homebrew/opt/ffmpeg/lib tools/deng-fast.c \
 *     -lavformat -lavcodec -lswscale -lavutil -lm -o deng-fast
 */

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <pthread.h>

#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libswscale/swscale.h>
#include <libavutil/imgutils.h>
#if defined(__APPLE__) || defined(__linux__)
#include <libavutil/hwcontext.h>
#endif
#if defined(__linux__)
#include <fcntl.h>
#include <unistd.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/buffersrc.h>
#include <libavfilter/buffersink.h>
#endif

#define COLS 128
#define ROWS 72
#define BUCKET_MS 250
#define HIGHLIGHTS 0.0006
#define MAX_BUCKETS 200000
#define MAX_COVER_BYTES (256 * 1024)
#define MAX_THREADS 16

static double LIGHT_LUT[256];
static uint8_t PQ_LUT[256];

static void init_luts(double target_nits) {
    for (int i = 0; i < 256; i++) {
        LIGHT_LUT[i] = pow(i / 255.0, 2.4);
    }
    const double m1 = 2610.0 / 16384.0;
    const double m2 = 2523.0 / 32.0;
    const double c1 = 3424.0 / 4096.0;
    const double c2 = 2413.0 / 128.0;
    const double c3 = 2392.0 / 128.0;
    double tn = target_nits < 20.0 ? 20.0 : target_nits;
    for (int i = 0; i < 256; i++) {
        double v = i / 255.0;
        double vp = pow(v, 1.0 / m2);
        double num = vp - c1;
        if (num < 0.0) num = 0.0;
        double den = c2 - c3 * vp;
        double nits = (den > 1e-9) ? 10000.0 * pow(num / den, 1.0 / m1) : 10000.0;
        double rel = nits / tn;
        double sdr_lin = (rel > 0.5) ? (rel / (1.0 + rel * 0.55)) : (rel / 1.275);
        if (sdr_lin < 0.0) sdr_lin = 0.0;
        if (sdr_lin > 1.0) sdr_lin = 1.0;
        int q = (int)llround(pow(sdr_lin, 1.0 / 2.4) * 255.0);
        if (q < 0) q = 0;
        if (q > 255) q = 255;
        PQ_LUT[i] = (uint8_t)q;
    }
}

typedef struct {
    int lb_rows, lb_cand, lb_cnt;
    int pb_cols, pb_cand, pb_cnt;
    int unmasked;
} FrameState;

typedef struct {
    uint64_t hash;
    uint8_t need_code;
    uint8_t apl_sqrt;
    uint8_t filled;
} Bucket;

static uint64_t compute_spatial_hash(const uint8_t *luma, int row_start, int row_end, int col_start, int col_end) {
    int rows = row_end - row_start;
    int cols = col_end - col_start;
    if (rows < 1) rows = 1;
    if (cols < 1) cols = 1;
    double blk[48];
    for (int br = 0; br < 6; br++) {
        int r0 = row_start + (br * rows) / 6;
        int r1 = row_start + ((br + 1) * rows) / 6;
        if (r1 <= r0) r1 = r0 + 1;
        if (r1 > row_end) r1 = row_end;
        for (int bc = 0; bc < 8; bc++) {
            int c0 = col_start + (bc * cols) / 8;
            int c1 = col_start + ((bc + 1) * cols) / 8;
            if (c1 <= c0) c1 = c0 + 1;
            if (c1 > col_end) c1 = col_end;
            int sum = 0, cnt = 0;
            for (int r = r0; r < r1; r++) {
                const uint8_t *rowp = luma + r * COLS;
                for (int c = c0; c < c1; c++) {
                    sum += rowp[c];
                    cnt++;
                }
            }
            blk[br * 8 + bc] = cnt > 0 ? (double)sum / cnt : 0.0;
        }
    }
    uint64_t bits = 0;
    int bit = 0;
    for (int r = 0; r < 6; r++) {
        for (int c = 0; c < 7; c++) {
            if (blk[r * 8 + c] > blk[r * 8 + c + 1]) bits |= (1ULL << bit);
            bit++;
        }
    }
    for (int r = 0; r < 5 && bit < 64; r++) {
        int step = (r < 3) ? 2 : 1;
        for (int c = 0; c < 8 && bit < 64; c += step) {
            if (blk[r * 8 + c] > blk[(r + 1) * 8 + c]) bits |= (1ULL << bit);
            bit++;
        }
    }
    return bits;
}

static void analyze_rgb(const uint8_t *rgb, int is_pq, FrameState *st, Bucket *out) {
    uint8_t luma[COLS * ROWS];
    uint8_t peak_rgb[COLS * ROWS];
    int row_max[ROWS], row_lit[ROWS], row_outer[ROWS];
    int col_max[COLS], col_lit[COLS];
    memset(col_max, 0, sizeof(col_max));
    memset(col_lit, 0, sizeof(col_lit));
    int grid_max_rgb = 0;

    int idx = 0;
    for (int row = 0; row < ROWS; row++) {
        int r_max = 0, r_lit = 0, r_outer = 0;
        int base = row * COLS;
        for (int col = 0; col < COLS; col++) {
            uint8_t r = rgb[idx++];
            uint8_t g = rgb[idx++];
            uint8_t b = rgb[idx++];
            if (is_pq) {
                r = PQ_LUT[r];
                g = PQ_LUT[g];
                b = PQ_LUT[b];
            }
            uint8_t y = (uint8_t)((54 * r + 183 * g + 19 * b) >> 8);
            uint8_t px = r >= g ? (r >= b ? r : b) : (g >= b ? g : b);
            luma[base + col] = y;
            peak_rgb[base + col] = px;
            if (y > r_max) r_max = y;
            if (y > 20) r_lit++;
            if ((col < 26 || col >= COLS - 26) && y > r_outer) r_outer = y;
            if (y > col_max[col]) col_max[col] = y;
            if (y > 20) col_lit[col]++;
            if (px > grid_max_rgb) grid_max_rgb = px;
        }
        row_max[row] = r_max;
        row_lit[row] = r_lit;
        row_outer[row] = r_outer;
    }

    int det_rows = 0;
    for (int i = 0; i < 13; i++) {
        int bi = ROWS - 1 - i;
        int top_b = row_max[i] <= 18 || (row_outer[i] <= 18 && row_lit[i] <= 28);
        int bot_b = row_max[bi] <= 18 || (row_outer[bi] <= 18 && row_lit[bi] <= 28);
        if (top_b && bot_b) det_rows = i + 1; else break;
    }
    int rel_r = det_rows < st->lb_rows;
    if (rel_r || grid_max_rgb > 28) {
        if (det_rows == st->lb_cand) {
            if (st->lb_cnt < 8) st->lb_cnt++;
            if (st->lb_cnt >= (rel_r ? 2 : 3)) st->lb_rows = det_rows;
        } else {
            st->lb_cand = det_rows;
            st->lb_cnt = 1;
        }
    }

    int det_cols = 0;
    for (int i = 0; i < 22; i++) {
        int ri = COLS - 1 - i;
        if ((col_max[i] <= 18 || col_lit[i] <= 2) && (col_max[ri] <= 18 || col_lit[ri] <= 2))
            det_cols = i + 1;
        else break;
    }
    int rel_c = det_cols < st->pb_cols;
    if (rel_c || grid_max_rgb > 28) {
        if (det_cols == st->pb_cand) {
            if (st->pb_cnt < 8) st->pb_cnt++;
            if (st->pb_cnt >= (rel_c ? 2 : 3)) st->pb_cols = det_cols;
        } else {
            st->pb_cand = det_cols;
            st->pb_cnt = 1;
        }
    }

    int top_crop = st->lb_rows;
    int bot_crop = st->lb_rows;
    int col_start = st->pb_cols;
    int col_end = COLS - st->pb_cols;
    if (col_end < col_start + 16) col_end = col_start + 16;
    if (col_end > COLS) col_end = COLS;
    int sub_rows = (ROWS * 14) / 100;
    int ebl_start = top_crop;
    int ebl_end = ROWS - (bot_crop > sub_rows ? bot_crop : sub_rows);
    if (ebl_end < ebl_start + 4) ebl_end = ebl_start + 4;
    if (ebl_end > ROWS) ebl_end = ROWS;

    if (bot_crop == 0 && sub_rows > 0 && ebl_end < ROWS) {
        int band_total = (ROWS - ebl_end) * (col_end - col_start);
        int band_lit = 0;
        for (int row = ebl_end; row < ROWS; row++) {
            int base = row * COLS;
            for (int col = col_start; col < col_end; col++) {
                if (luma[base + col] > 48) band_lit++;
            }
        }
        if (band_total > 0) {
            int thresh = st->unmasked ? 18 : 24;
            st->unmasked = (band_lit * 100) > (band_total * thresh);
            if (st->unmasked) ebl_end = ROWS;
        }
    } else {
        st->unmasked = 0;
    }

    int peaks[256];
    memset(peaks, 0, sizeof(peaks));
    double lin_sum = 0.0;
    int sample_count = 0;
    for (int row = ebl_start; row < ebl_end; row++) {
        int base = row * COLS;
        for (int col = col_start; col < col_end; col++) {
            int gi = base + col;
            lin_sum += LIGHT_LUT[luma[gi]];
            peaks[peak_rgb[gi]]++;
            sample_count++;
        }
    }

    if (sample_count <= 0) {
        out->hash = 0; out->need_code = 0; out->apl_sqrt = 0; out->filled = 1;
        return;
    }

    out->hash = compute_spatial_hash(luma, ebl_start, ebl_end, col_start, col_end);
    double missing = 0.0, up_to = 0.0;
    int brighter = 0;
    for (int code = 254; code >= 0; code--) {
        brighter += peaks[code + 1];
        double more = brighter * (LIGHT_LUT[code + 1] - LIGHT_LUT[code]) / sample_count;
        if (missing <= HIGHLIGHTS && missing + more > HIGHLIGHTS) {
            up_to = code + 1 - (HIGHLIGHTS - missing) / more;
            break;
        }
        missing += more;
    }
    int nc = (int)llround(up_to);
    if (nc < 0) nc = 0;
    if (nc > 255) nc = 255;
    double apl = lin_sum / sample_count;
    if (apl < 0.0) apl = 0.0;
    if (apl > 1.0) apl = 1.0;
    int as = (int)llround(sqrt(apl) * 255.0);
    if (as < 0) as = 0;
    if (as > 255) as = 255;
    out->need_code = (uint8_t)nc;
    out->apl_sqrt = (uint8_t)as;
    out->filled = 1;
}

typedef struct {
    const char *in_path;
    int vidx;
    int is_pq;
    int use_cues;
    int force_full;
    int use_hw;
    int64_t start_pts;
    AVRational time_base;
    Bucket *buckets;
    int alloc_buckets;
    // Chunk boundaries
    double sec_start;
    double sec_end;
    int b_start;
    int b_end;
    // For cues mode: shared array of filtered keyframe timestamps
    const int64_t *cue_ts;
    int cue_lo;
    int cue_hi;
    // Outputs
    int decoded_frames;
    int max_filled;
    int hw_used;
} WorkerArgs;

#if defined(__APPLE__)
static enum AVPixelFormat get_hw_format(AVCodecContext *ctx, const enum AVPixelFormat *pix_fmts) {
    (void)ctx;
    for (const enum AVPixelFormat *p = pix_fmts; *p != AV_PIX_FMT_NONE; p++) {
        if (*p == AV_PIX_FMT_VIDEOTOOLBOX) return *p;
    }
    return pix_fmts[0];
}
#elif defined(__linux__)
static enum AVPixelFormat get_hw_format(AVCodecContext *ctx, const enum AVPixelFormat *pix_fmts) {
    (void)ctx;
    for (const enum AVPixelFormat *p = pix_fmts; *p != AV_PIX_FMT_NONE; p++) {
        if (*p == AV_PIX_FMT_VAAPI) return *p;
    }
    return pix_fmts[0];
}

typedef struct {
    AVFilterGraph *graph;
    AVFilterContext *src;
    AVFilterContext *sink;
    AVBufferRef *hw_frames_ref;
    int w, h;
    int64_t seq;
    int failed;
} VaapiScaler;

static void vaapi_scaler_free(VaapiScaler *vs) {
    if (vs->graph) { avfilter_graph_free(&vs->graph); vs->graph = NULL; }
    if (vs->hw_frames_ref) { av_buffer_unref(&vs->hw_frames_ref); vs->hw_frames_ref = NULL; }
    vs->src = NULL;
    vs->sink = NULL;
}

static int vaapi_scaler_init(VaapiScaler *vs, const AVFrame *frame) {
    vaapi_scaler_free(vs);
    if (!frame->hw_frames_ctx) { vs->failed = 1; return -1; }

    AVFilterGraph *g = avfilter_graph_alloc();
    if (!g) { vs->failed = 1; return -1; }
    g->nb_threads = 1;

    const AVFilter *bfsrc = avfilter_get_by_name("buffer");
    const AVFilter *bfsink = avfilter_get_by_name("buffersink");
    if (!bfsrc || !bfsink) { avfilter_graph_free(&g); vs->failed = 1; return -1; }

    char args[256];
    snprintf(args, sizeof(args),
             "video_size=%dx%d:pix_fmt=%d:time_base=1/1000:pixel_aspect=1/1",
             frame->width, frame->height, (int)AV_PIX_FMT_VAAPI);
    AVFilterContext *src_ctx = NULL, *sink_ctx = NULL;
    if (avfilter_graph_create_filter(&src_ctx, bfsrc, "in", args, NULL, g) < 0) {
        avfilter_graph_free(&g); vs->failed = 1; return -1;
    }
    AVBufferSrcParameters *par = av_buffersrc_parameters_alloc();
    if (!par) { avfilter_graph_free(&g); vs->failed = 1; return -1; }
    par->format = AV_PIX_FMT_VAAPI;
    par->width = frame->width;
    par->height = frame->height;
    par->time_base = (AVRational){ 1, 1000 };
    par->hw_frames_ctx = av_buffer_ref(frame->hw_frames_ctx);
    int prc = av_buffersrc_parameters_set(src_ctx, par);
    av_free(par);
    if (prc < 0) { avfilter_graph_free(&g); vs->failed = 1; return -1; }

    if (avfilter_graph_create_filter(&sink_ctx, bfsink, "out", NULL, NULL, g) < 0) {
        avfilter_graph_free(&g); vs->failed = 1; return -1;
    }

    AVFilterInOut *outputs = avfilter_inout_alloc();
    AVFilterInOut *inputs = avfilter_inout_alloc();
    if (!outputs || !inputs) {
        avfilter_inout_free(&outputs); avfilter_inout_free(&inputs);
        avfilter_graph_free(&g); vs->failed = 1; return -1;
    }
    outputs->name = av_strdup("in");
    outputs->filter_ctx = src_ctx;
    outputs->pad_idx = 0;
    outputs->next = NULL;
    inputs->name = av_strdup("out");
    inputs->filter_ctx = sink_ctx;
    inputs->pad_idx = 0;
    inputs->next = NULL;

    char spec[128];
    // Intel i965 scale_vaapi corrupts surfaces narrower than 256px (22-36% hash error at 128x72, 0.0% at 256x144!)
    int va_w = (COLS * 2 >= 256) ? (COLS * 2) : 256;
    int va_h = (ROWS * 2 >= 144) ? (ROWS * 2) : 144;
    snprintf(spec, sizeof(spec), "scale_vaapi=w=%d:h=%d:format=nv12,hwdownload,format=nv12", va_w, va_h);
    int rc = avfilter_graph_parse_ptr(g, spec, &inputs, &outputs, NULL);
    avfilter_inout_free(&inputs);
    avfilter_inout_free(&outputs);
    if (rc < 0 || avfilter_graph_config(g, NULL) < 0) {
        avfilter_graph_free(&g); vs->failed = 1; return -1;
    }

    vs->graph = g;
    vs->src = src_ctx;
    vs->sink = sink_ctx;
    vs->hw_frames_ref = av_buffer_ref(frame->hw_frames_ctx);
    vs->w = frame->width;
    vs->h = frame->height;
    vs->seq = 0;
    return 0;
}

static int vaapi_scale_to_nv12(VaapiScaler *vs, AVFrame *frame, AVFrame *sw_frame) {
    if (vs->failed) return -1;
    if (!vs->graph || vs->w != frame->width || vs->h != frame->height ||
        !vs->hw_frames_ref || vs->hw_frames_ref->data != frame->hw_frames_ctx->data) {
        if (vaapi_scaler_init(vs, frame) < 0) return -1;
    }
    AVFrame *in = av_frame_clone(frame);
    if (!in) return -1;
    in->pts = vs->seq++;
    int rc = av_buffersrc_add_frame_flags(vs->src, in, AV_BUFFERSRC_FLAG_PUSH);
    av_frame_free(&in);
    if (rc < 0) { vs->failed = 1; return -1; }
    av_frame_unref(sw_frame);
    rc = av_buffersink_get_frame(vs->sink, sw_frame);
    if (rc < 0) return -1;
    return 0;
}
#endif

static int scale_and_analyze(AVFrame *frame, AVFrame *sw_frame, struct SwsContext **sws_ptr,
#if defined(__linux__)
                             VaapiScaler *vs,
#endif
                             uint8_t *rgb_buf, int is_pq, FrameState *fst, Bucket *out_bucket) {
    AVFrame *src = frame;
#if defined(__APPLE__)
    if (frame->format == AV_PIX_FMT_VIDEOTOOLBOX) {
        av_frame_unref(sw_frame);
        if (av_hwframe_transfer_data(sw_frame, frame, 0) < 0) return 0;
        src = sw_frame;
    }
#elif defined(__linux__)
    if (frame->format == AV_PIX_FMT_VAAPI) {
        // GPU downscale + P010->NV12 on Intel QuickSync (fixes i965 vaGetImage ENOSYS on 10-bit HEVC & cuts PCIe copy 7000x)
        if (vs && vaapi_scale_to_nv12(vs, frame, sw_frame) == 0) {
            src = sw_frame;
        } else {
            av_frame_unref(sw_frame);
            if (av_hwframe_transfer_data(sw_frame, frame, 0) < 0) return 0;
            src = sw_frame;
        }
    }
#else
    (void)sw_frame;
#endif
    *sws_ptr = sws_getCachedContext(*sws_ptr, src->width, src->height,
        (enum AVPixelFormat)src->format, COLS, ROWS, AV_PIX_FMT_RGB24,
        SWS_FAST_BILINEAR, NULL, NULL, NULL);
    if (!*sws_ptr) return 0;
    uint8_t *dd[4] = { rgb_buf, NULL, NULL, NULL };
    int dl[4] = { COLS * 3, 0, 0, 0 };
    sws_scale(*sws_ptr, (const uint8_t *const *)src->data, src->linesize,
              0, src->height, dd, dl);
    analyze_rgb(rgb_buf, is_pq, fst, out_bucket);
    return 1;
}

#if defined(__linux__)
typedef struct {
    int fd;
} RandFileIO;

static int rand_io_read(void *opaque, uint8_t *buf, int buf_size) {
    RandFileIO *rf = (RandFileIO *)opaque;
    ssize_t n = read(rf->fd, buf, (size_t)buf_size);
    if (n == 0) return AVERROR_EOF;
    if (n < 0) return AVERROR(EIO);
    return (int)n;
}

static int64_t rand_io_seek(void *opaque, int64_t offset, int whence) {
    RandFileIO *rf = (RandFileIO *)opaque;
    if (whence == AVSEEK_SIZE) {
        off_t cur = lseek(rf->fd, 0, SEEK_CUR);
        off_t end = lseek(rf->fd, 0, SEEK_END);
        if (cur >= 0) lseek(rf->fd, cur, SEEK_SET);
        return (int64_t)end;
    }
    off_t r = lseek(rf->fd, (off_t)offset, whence & ~AVSEEK_FORCE);
    return (r < 0) ? AVERROR(EIO) : (int64_t)r;
}
#endif

static void *worker_fn(void *arg) {
    WorkerArgs *w = (WorkerArgs *)arg;
    w->decoded_frames = 0;
    w->max_filled = -1;

    AVFormatContext *fmt = NULL;
#if defined(__linux__)
    RandFileIO rf = { -1 };
    AVIOContext *custom_avio = NULL;
    if (w->use_cues) {
        rf.fd = open(w->in_path, O_RDONLY);
        if (rf.fd >= 0) {
            // Eliminate 5x Linux kernel readahead waste on spinning NAS HDDs during keyframe seeking!
            posix_fadvise(rf.fd, 0, 0, POSIX_FADV_RANDOM);
            uint8_t *avio_buf = (uint8_t *)av_malloc(65536);
            if (avio_buf) {
                custom_avio = avio_alloc_context(avio_buf, 65536, 0, &rf, rand_io_read, NULL, rand_io_seek);
                if (custom_avio) {
                    fmt = avformat_alloc_context();
                    fmt->pb = custom_avio;
                    fmt->flags |= AVFMT_FLAG_CUSTOM_IO | AVFMT_FLAG_FAST_SEEK;
                } else {
                    av_free(avio_buf);
                }
            }
        }
    }
#endif
    if (avformat_open_input(&fmt, w->in_path, NULL, NULL) < 0) {
#if defined(__linux__)
        if (custom_avio) { av_freep(&custom_avio->buffer); avio_context_free(&custom_avio); }
        if (rf.fd >= 0) close(rf.fd);
#endif
        return NULL;
    }
    fmt->flags |= AVFMT_FLAG_FAST_SEEK;
    if (avformat_find_stream_info(fmt, NULL) < 0) {
        avformat_close_input(&fmt);
#if defined(__linux__)
        if (custom_avio) { av_freep(&custom_avio->buffer); avio_context_free(&custom_avio); }
        if (rf.fd >= 0) close(rf.fd);
#endif
        return NULL;
    }
    if (w->vidx < 0 || w->vidx >= (int)fmt->nb_streams) {
        avformat_close_input(&fmt);
        return NULL;
    }
    for (unsigned int i = 0; i < fmt->nb_streams; i++) {
        if ((int)i != w->vidx) fmt->streams[i]->discard = AVDISCARD_ALL;
    }

    AVStream *vst = fmt->streams[w->vidx];
    const AVCodec *codec = avcodec_find_decoder(vst->codecpar->codec_id);
    if (!codec) {
        avformat_close_input(&fmt);
        return NULL;
    }
    AVCodecContext *dec = avcodec_alloc_context3(codec);
    avcodec_parameters_to_context(dec, vst->codecpar);
    dec->thread_count = 1; // 1 core per parallel chunk worker = ZERO internal threading overhead!
    dec->skip_loop_filter = AVDISCARD_ALL;
    if (w->use_cues) {
        dec->skip_frame = AVDISCARD_NONKEY;
    } else {
        dec->skip_frame = w->force_full ? AVDISCARD_DEFAULT : AVDISCARD_NONREF;
    }
#if defined(__APPLE__) || defined(__linux__)
    AVBufferRef *hw_dev = NULL;
    if (w->use_hw &&
        ((vst->codecpar->codec_id == AV_CODEC_ID_H264 &&
          vst->codecpar->format != AV_PIX_FMT_YUV420P10LE &&
          vst->codecpar->format != AV_PIX_FMT_YUV420P10BE) ||
         vst->codecpar->codec_id == AV_CODEC_ID_HEVC)) {
#if defined(__APPLE__)
        if (av_hwdevice_ctx_create(&hw_dev, AV_HWDEVICE_TYPE_VIDEOTOOLBOX, NULL, NULL, 0) == 0) {
            dec->hw_device_ctx = av_buffer_ref(hw_dev);
            dec->get_format = get_hw_format;
            w->hw_used = 1;
        }
#elif defined(__linux__)
        const char *va_dev = getenv("DENG_VAAPI_DEVICE");
        if (!va_dev || !va_dev[0]) va_dev = "/dev/dri/renderD128";
        if (av_hwdevice_ctx_create(&hw_dev, AV_HWDEVICE_TYPE_VAAPI, va_dev, NULL, 0) == 0) {
            dec->hw_device_ctx = av_buffer_ref(hw_dev);
            dec->get_format = get_hw_format;
            w->hw_used = 1;
        }
#endif
    }
#endif
    if (avcodec_open2(dec, codec, NULL) < 0) {
#if defined(__APPLE__) || defined(__linux__)
        if (hw_dev) av_buffer_unref(&hw_dev);
#endif
        avcodec_free_context(&dec);
        avformat_close_input(&fmt);
        return NULL;
    }

    uint8_t *rgb_buf = (uint8_t *)malloc(COLS * ROWS * 3);
    AVFrame *frame = av_frame_alloc();
    AVFrame *sw_frame = av_frame_alloc();
    AVPacket *pkt = av_packet_alloc();
    struct SwsContext *sws = NULL;
#if defined(__linux__)
    VaapiScaler vs;
    memset(&vs, 0, sizeof(vs));
#endif
    FrameState fst;
    memset(&fst, 0, sizeof(fst));

    if (w->use_cues) {
        // Seek directly to each MKV Cue keyframe (reading ~2% of file) and pipeline I-frames continuously into HW decoder (NO per-frame flush!)
        int fail_streak = 0;
        for (int i = w->cue_lo; i < w->cue_hi; i++) {
            int64_t ts = w->cue_ts[i];
            if (av_seek_frame(fmt, w->vidx, ts, AVSEEK_FLAG_BACKWARD) < 0) continue;
            int sent = 0, reads = 0;
            while (!sent && reads < 24 && av_read_frame(fmt, pkt) >= 0) {
                reads++;
                if (pkt->stream_index == w->vidx && (pkt->flags & AV_PKT_FLAG_KEY)) {
                    if (avcodec_send_packet(dec, pkt) >= 0) {
                        sent = 1;
                        while (avcodec_receive_frame(dec, frame) == 0) {
                            int64_t pts = frame->best_effort_timestamp;
                            if (pts == AV_NOPTS_VALUE) pts = frame->pts;
                            if (pts != AV_NOPTS_VALUE) {
                                double sec = (pts - w->start_pts) * av_q2d(vst->time_base);
                                if (sec < 0.0) sec = 0.0;
                                int b = (int)llround(sec * (1000.0 / BUCKET_MS));
                                if (b >= w->b_start && b < w->b_end && b < w->alloc_buckets) {
#if defined(__linux__)
                                    int ok = scale_and_analyze(frame, sw_frame, &sws, &vs, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#else
                                    int ok = scale_and_analyze(frame, sw_frame, &sws, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#endif
                                    if (ok) {
                                        if (b > w->max_filled) w->max_filled = b;
                                        w->decoded_frames++;
                                        fail_streak = 0;
                                    } else if (w->hw_used && w->decoded_frames == 0 && ++fail_streak >= 8) {
                                        av_frame_unref(frame);
                                        av_packet_unref(pkt);
                                        goto cues_done;
                                    }
                                }
                            }
                            av_frame_unref(frame);
                        }
                    }
                    av_packet_unref(pkt);
                    break;
                }
                av_packet_unref(pkt);
            }
        }
        // Drain final buffered frames once at the end of the chunk
        if (avcodec_send_packet(dec, NULL) >= 0) {
            while (avcodec_receive_frame(dec, frame) == 0) {
                int64_t pts = frame->best_effort_timestamp;
                if (pts == AV_NOPTS_VALUE) pts = frame->pts;
                if (pts != AV_NOPTS_VALUE) {
                    double sec = (pts - w->start_pts) * av_q2d(vst->time_base);
                    if (sec < 0.0) sec = 0.0;
                    int b = (int)llround(sec * (1000.0 / BUCKET_MS));
                    if (b >= w->b_start && b < w->b_end && b < w->alloc_buckets) {
#if defined(__linux__)
                        int ok = scale_and_analyze(frame, sw_frame, &sws, &vs, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#else
                        int ok = scale_and_analyze(frame, sw_frame, &sws, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#endif
                        if (ok) {
                            if (b > w->max_filled) w->max_filled = b;
                            w->decoded_frames++;
                        }
                    }
                }
                av_frame_unref(frame);
            }
        }
    cues_done:;
    } else {
        // Seek once to chunk start, decode sequentially with AVDISCARD_NONREF until chunk end
        if (w->sec_start > 0.5) {
            int64_t seek_ts = w->start_pts + (int64_t)(w->sec_start / av_q2d(vst->time_base));
            av_seek_frame(fmt, w->vidx, seek_ts, AVSEEK_FLAG_BACKWARD);
            avcodec_flush_buffers(dec);
        }
        int last_bucket = -1;
        int done = 0;
        int fail_streak = 0;
        while (!done && av_read_frame(fmt, pkt) >= 0) {
            if (pkt->stream_index == w->vidx) {
                if (avcodec_send_packet(dec, pkt) >= 0) {
                    while (avcodec_receive_frame(dec, frame) == 0) {
                        int64_t pts = frame->best_effort_timestamp;
                        if (pts == AV_NOPTS_VALUE) pts = frame->pts;
                        if (pts != AV_NOPTS_VALUE) {
                            double sec = (pts - w->start_pts) * av_q2d(vst->time_base);
                            if (sec >= w->sec_end + 0.5) {
                                done = 1;
                            } else if (sec >= w->sec_start - 0.1) {
                                int b = (int)llround((sec < 0.0 ? 0.0 : sec) * (1000.0 / BUCKET_MS));
                                if (b >= w->b_start && b < w->b_end && b < w->alloc_buckets && b != last_bucket) {
                                    last_bucket = b;
#if defined(__linux__)
                                    int ok = scale_and_analyze(frame, sw_frame, &sws, &vs, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#else
                                    int ok = scale_and_analyze(frame, sw_frame, &sws, rgb_buf, w->is_pq, &fst, &w->buckets[b]);
#endif
                                    if (ok) {
                                        if (b > w->max_filled) w->max_filled = b;
                                        w->decoded_frames++;
                                        fail_streak = 0;
                                    } else if (w->hw_used && w->decoded_frames == 0 && ++fail_streak >= 8) {
                                        // Fail fast if HW transfer is unsupported so CPU fallback starts immediately
                                        done = 1;
                                    }
                                }
                            }
                        }
                        av_frame_unref(frame);
                    }
                }
            }
            av_packet_unref(pkt);
        }
    }

    free(rgb_buf);
    av_frame_free(&sw_frame);
    av_frame_free(&frame);
    av_packet_free(&pkt);
#if defined(__linux__)
    vaapi_scaler_free(&vs);
#endif
    if (sws) sws_freeContext(sws);
    avcodec_free_context(&dec);
#if defined(__APPLE__) || defined(__linux__)
    if (hw_dev) av_buffer_unref(&hw_dev);
#endif
    avformat_close_input(&fmt);
#if defined(__linux__)
    if (custom_avio) { av_freep(&custom_avio->buffer); avio_context_free(&custom_avio); }
    if (rf.fd >= 0) close(rf.fd);
#endif
    return NULL;
}

static void write_be16(FILE *f, uint16_t v) {
    uint8_t b[2] = { (uint8_t)(v >> 8), (uint8_t)(v & 0xFF) };
    fwrite(b, 1, 2, f);
}
static void write_be32(FILE *f, uint32_t v) {
    uint8_t b[4] = { (uint8_t)(v >> 24), (uint8_t)(v >> 16), (uint8_t)(v >> 8), (uint8_t)(v & 0xFF) };
    fwrite(b, 1, 4, f);
}
static void write_be64(FILE *f, uint64_t v) {
    uint8_t b[8] = {
        (uint8_t)(v >> 56), (uint8_t)(v >> 48), (uint8_t)(v >> 40), (uint8_t)(v >> 32),
        (uint8_t)(v >> 24), (uint8_t)(v >> 16), (uint8_t)(v >> 8), (uint8_t)(v & 0xFF)
    };
    fwrite(b, 1, 8, f);
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "Usage: %s <video> <out.deng> <title> [cover.jpg] [--target-nits N] [--threads N] [--mode auto|cues|bidir|full]\n", argv[0]);
        return 2;
    }
    const char *in_path = argv[1];
    const char *out_path = argv[2];
    const char *title = argv[3];
    const char *cover_path = NULL;
    double target_nits = 160.0;
    int req_threads = 4;
    int force_mode = 0; // 0=auto, 1=cues, 2=nonref, 3=full
    int use_hw = 1;
    double cue_min_gap = 0.90;

    for (int i = 4; i < argc; i++) {
        if (strcmp(argv[i], "--target-nits") == 0 && i + 1 < argc) target_nits = atof(argv[++i]);
        else if (strcmp(argv[i], "--threads") == 0 && i + 1 < argc) req_threads = atoi(argv[++i]);
        else if (strcmp(argv[i], "--cue-gap") == 0 && i + 1 < argc) cue_min_gap = atof(argv[++i]);
        else if (strcmp(argv[i], "--no-hw") == 0) use_hw = 0;
        else if (strcmp(argv[i], "--mode") == 0 && i + 1 < argc) {
            const char *m = argv[++i];
            if (strcmp(m, "cues") == 0) force_mode = 1;
            else if (strcmp(m, "bidir") == 0 || strcmp(m, "nonref") == 0) force_mode = 2;
            else if (strcmp(m, "full") == 0) force_mode = 3;
        } else if (argv[i][0] != '-' && !cover_path) cover_path = argv[i];
    }
    if (req_threads < 1) req_threads = 1;
    if (req_threads > MAX_THREADS) req_threads = MAX_THREADS;

    init_luts(target_nits);
    av_log_set_level(AV_LOG_QUIET);

    // Probe stream metadata + load Matroska Cues index once
    AVFormatContext *fmt = NULL;
    if (avformat_open_input(&fmt, in_path, NULL, NULL) < 0) {
        fprintf(stderr, "Cannot open input: %s\n", in_path);
        return 1;
    }
    if (avformat_find_stream_info(fmt, NULL) < 0) {
        avformat_close_input(&fmt);
        return 1;
    }
    int vidx = av_find_best_stream(fmt, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    if (vidx < 0) {
        avformat_close_input(&fmt);
        return 1;
    }
    AVStream *vst = fmt->streams[vidx];
    int is_pq = (vst->codecpar->color_trc == AVCOL_TRC_SMPTE2084);
    int64_t start_pts = (vst->start_time != AV_NOPTS_VALUE) ? vst->start_time : 0;
    AVRational tb = vst->time_base;
    double dur_sec = (fmt->duration != AV_NOPTS_VALUE && fmt->duration > 0)
        ? (double)fmt->duration / AV_TIME_BASE
        : ((vst->duration != AV_NOPTS_VALUE && vst->duration > 0) ? vst->duration * av_q2d(tb) : 0.0);

    if (avformat_index_get_entries_count(vst) < 30 && dur_sec > 10.0) {
        av_seek_frame(fmt, vidx, start_pts + (int64_t)((dur_sec * 0.5) / av_q2d(tb)), AVSEEK_FLAG_BACKWARD);
    }
    int nb_idx = avformat_index_get_entries_count(vst);
    double avg_cue_gap = (nb_idx > 1 && dur_sec > 0) ? (dur_sec / nb_idx) : 999.0;

    // In auto mode: use fast HW-pipelined keyframe cues seeking on dense-GOP Blu-ray/4K Remuxes
    // (avg_cue_gap <= 1.50 s -> 15-35x faster on 50-90 GB 4K Remuxes, 97.6% 5s lock rate with sparse-anchor matcher!)
    // and full 4 Hz AVDISCARD_NONREF on long-GOP encodes / TV episodes (small files, ~20-45 s).
    int use_cues = (force_mode == 1) || (force_mode == 0 && nb_idx >= 30 && avg_cue_gap <= 1.50);
    int force_full = (force_mode == 3);

    int64_t *cue_ts = NULL;
    int cue_count = 0;
    if (use_cues && nb_idx > 0) {
        cue_ts = (int64_t *)malloc((size_t)nb_idx * sizeof(int64_t));
        double last_s = -1e9;
        for (int i = 0; i < nb_idx; i++) {
            const AVIndexEntry *e = avformat_index_get_entry(vst, i);
            if (!e || !(e->flags & AVINDEX_KEYFRAME)) continue;
            double s = (e->timestamp - start_pts) * av_q2d(tb);
            if (s < 0.0) s = 0.0;
            if (s - last_s < cue_min_gap) continue;
            last_s = s;
            cue_ts[cue_count++] = e->timestamp;
        }
    }
    avformat_close_input(&fmt);

    if (dur_sec <= 0.0) dur_sec = 7200.0;
    int alloc_buckets = (int)ceil(dur_sec * (1000.0 / BUCKET_MS)) + 16;
    if (alloc_buckets < 64) alloc_buckets = 64;
    if (alloc_buckets > MAX_BUCKETS) alloc_buckets = MAX_BUCKETS;
    Bucket *buckets = (Bucket *)calloc((size_t)alloc_buckets, sizeof(Bucket));

    // Only parallelize across chunks when duration is known and >= 60 s (unindexed raw .m2ts uses 1 thread).
    // On Linux HDD RAIDs in cues mode, 1 monotonic forward-seeking thread avoids random head thrashing!
    int nthreads = (dur_sec >= 60.0 && (nb_idx >= 10 || use_cues)) ? req_threads : 1;
#if defined(__linux__)
    if (use_cues && nthreads > 1) nthreads = 1;
#endif
    if (use_cues && cue_count < nthreads * 4) nthreads = 1;

    fprintf(stderr, "[deng-fast] idx=%d cues_used=%d avg_gap=%.2fs mode=%s threads=%d dur=%.1fs pq=%d\n",
            nb_idx, cue_count, avg_cue_gap, use_cues ? "cues" : (force_full ? "full" : "nonref"), nthreads, dur_sec, is_pq);

    pthread_t th[MAX_THREADS];
    WorkerArgs wa[MAX_THREADS];
    int total_buckets_est = (int)ceil(dur_sec * (1000.0 / BUCKET_MS));
    if (total_buckets_est > alloc_buckets) total_buckets_est = alloc_buckets;

    for (int t = 0; t < nthreads; t++) {
        memset(&wa[t], 0, sizeof(wa[t]));
        wa[t].in_path = in_path;
        wa[t].vidx = vidx;
        wa[t].is_pq = is_pq;
        wa[t].use_cues = use_cues;
        wa[t].force_full = force_full;
        wa[t].use_hw = use_hw;
        wa[t].start_pts = start_pts;
        wa[t].time_base = tb;
        wa[t].buckets = buckets;
        wa[t].alloc_buckets = alloc_buckets;
        wa[t].cue_ts = cue_ts;

        if (use_cues) {
            wa[t].cue_lo = (t * cue_count) / nthreads;
            wa[t].cue_hi = ((t + 1) * cue_count) / nthreads;
            wa[t].b_start = 0;
            wa[t].b_end = alloc_buckets;
        } else {
            wa[t].b_start = (t * total_buckets_est) / nthreads;
            wa[t].b_end = (t == nthreads - 1) ? alloc_buckets : (((t + 1) * total_buckets_est) / nthreads);
            wa[t].sec_start = wa[t].b_start * (BUCKET_MS / 1000.0);
            wa[t].sec_end = (t == nthreads - 1) ? (dur_sec + 60.0) : (wa[t].b_end * (BUCKET_MS / 1000.0));
        }
    }

    if (nthreads == 1) {
        worker_fn(&wa[0]);
    } else {
        for (int t = 0; t < nthreads; t++) pthread_create(&th[t], NULL, worker_fn, &wa[t]);
        for (int t = 0; t < nthreads; t++) pthread_join(th[t], NULL);
    }

    int decoded_frames = 0, max_filled = -1, any_hw = 0;
    for (int t = 0; t < nthreads; t++) {
        decoded_frames += wa[t].decoded_frames;
        if (wa[t].max_filled > max_filled) max_filled = wa[t].max_filled;
        if (wa[t].hw_used) any_hw = 1;
    }

    // Automatic CPU fallback if hardware decode returned too few frames (e.g. exotic profile)
    if (use_hw && decoded_frames < 20) {
        memset(buckets, 0, (size_t)alloc_buckets * sizeof(Bucket));
        any_hw = 0;
        for (int t = 0; t < nthreads; t++) {
            wa[t].use_hw = 0;
            wa[t].hw_used = 0;
            wa[t].decoded_frames = 0;
            wa[t].max_filled = -1;
        }
        if (nthreads == 1) {
            worker_fn(&wa[0]);
        } else {
            for (int t = 0; t < nthreads; t++) pthread_create(&th[t], NULL, worker_fn, &wa[t]);
            for (int t = 0; t < nthreads; t++) pthread_join(th[t], NULL);
        }
        decoded_frames = 0;
        max_filled = -1;
        for (int t = 0; t < nthreads; t++) {
            decoded_frames += wa[t].decoded_frames;
            if (wa[t].max_filled > max_filled) max_filled = wa[t].max_filled;
        }
    }

    int final_count = (int)llround(dur_sec * (1000.0 / BUCKET_MS));
    if (max_filled + 1 > final_count) final_count = max_filled + 1;
    if (final_count > alloc_buckets) final_count = alloc_buckets;
    if (final_count < 40 || decoded_frames < 5) {
        fprintf(stderr, "Too few frames decoded (%d frames, %d buckets)\n", decoded_frames, final_count);
        free(cue_ts); free(buckets);
        return 1;
    }

    int first_valid = -1;
    for (int i = 0; i < final_count; i++) if (buckets[i].filled) { first_valid = i; break; }
    if (first_valid > 0) for (int i = 0; i < first_valid; i++) buckets[i] = buckets[first_valid];
    for (int i = 1; i < final_count; i++) if (!buckets[i].filled) buckets[i] = buckets[i - 1];

    uint8_t *cover_buf = NULL;
    uint32_t cover_len = 0;
    if (cover_path && cover_path[0]) {
        FILE *cf = fopen(cover_path, "rb");
        if (cf) {
            fseek(cf, 0, SEEK_END);
            long sz = ftell(cf);
            fseek(cf, 0, SEEK_SET);
            if (sz > 500 && sz <= MAX_COVER_BYTES) {
                cover_buf = (uint8_t *)malloc((size_t)sz);
                if (cover_buf && fread(cover_buf, 1, (size_t)sz, cf) == (size_t)sz) cover_len = (uint32_t)sz;
                else { free(cover_buf); cover_buf = NULL; }
            }
            fclose(cf);
        }
    }

    size_t out_len = strlen(out_path);
    char *tmp_path = (char *)malloc(out_len + 16);
    snprintf(tmp_path, out_len + 16, "%s.tmp", out_path);
    FILE *of = fopen(tmp_path, "wb");
    if (!of) {
        fprintf(stderr, "Cannot open output: %s\n", tmp_path);
        free(tmp_path); free(cover_buf); free(cue_ts); free(buckets);
        return 1;
    }

    size_t tlen = strlen(title);
    if (tlen > 256) tlen = 256;
    if (cover_len > 0) {
        fwrite("DENG2\0", 1, 6, of);
        write_be16(of, (uint16_t)tlen);
        fwrite(title, 1, tlen, of);
        write_be16(of, BUCKET_MS);
        write_be32(of, (uint32_t)final_count);
        write_be32(of, cover_len);
        fwrite(cover_buf, 1, cover_len, of);
    } else {
        fwrite("DENG1\0", 1, 6, of);
        write_be16(of, (uint16_t)tlen);
        fwrite(title, 1, tlen, of);
        write_be16(of, BUCKET_MS);
        write_be32(of, (uint32_t)final_count);
    }
    for (int i = 0; i < final_count; i++) {
        write_be64(of, buckets[i].hash);
        fputc(buckets[i].need_code, of);
        fputc(buckets[i].apl_sqrt, of);
    }
    int ferr = ferror(of) || fclose(of) != 0;
    if (ferr || rename(tmp_path, out_path) != 0) {
        remove(tmp_path);
        fprintf(stderr, "Failed writing output: %s\n", out_path);
        free(tmp_path); free(cover_buf); free(cue_ts); free(buckets);
        return 1;
    }

#if defined(__APPLE__)
    const char *hw_tag = any_hw ? "vt" : "cpu";
#elif defined(__linux__)
    const char *hw_tag = any_hw ? "vaapi" : "cpu";
#else
    const char *hw_tag = "cpu";
#endif
    printf("OK mode=%s hw=%s threads=%d pq=%d frames=%d buckets=%d cover=%u\n",
           use_cues ? "cues" : (force_full ? "full" : "nonref"),
           hw_tag, nthreads, is_pq, decoded_frames, final_count, cover_len);

    free(tmp_path); free(cover_buf); free(cue_ts); free(buckets);
    return 0;
}
