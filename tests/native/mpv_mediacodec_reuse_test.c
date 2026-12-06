// Exercise stream-boundary compatibility using real libavcodec contexts.
#include <assert.h>
#include "video/decode/mediacodec_reuse.h"

static AVCodecContext *input(void)
{
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    assert(codec);
    AVCodecContext *ctx = avcodec_alloc_context3(codec);
    assert(ctx);
    ctx->codec_type = AVMEDIA_TYPE_VIDEO;
    ctx->codec_id = AV_CODEC_ID_H264;
    ctx->width = 1922;
    ctx->height = 1080;
    ctx->color_range = AVCOL_RANGE_MPEG;
    ctx->color_primaries = AVCOL_PRI_BT709;
    ctx->color_trc = AVCOL_TRC_BT709;
    ctx->colorspace = AVCOL_SPC_BT709;
    ctx->extradata_size = 4;
    ctx->extradata = av_mallocz(4 + AV_INPUT_BUFFER_PADDING_SIZE);
    assert(ctx->extradata);
    memcpy(ctx->extradata, "SPS1", 4);
    return ctx;
}

static bool matches(AVCodecContext *a, AVCodecContext *b)
{
    struct mp_mediacodec_key *x = mp_mediacodec_key_new(a);
    struct mp_mediacodec_key *y = mp_mediacodec_key_new(b);
    bool equal = mp_mediacodec_key_equal(x, y);
    mp_mediacodec_key_free(&x);
    mp_mediacodec_key_free(&y);
    return equal;
}

int main(void)
{
    AVCodecContext *a = input(), *b = input();
    a->opaque = a;
    b->opaque = b;
    a->pkt_timebase = (AVRational){1, 12800};
    b->pkt_timebase = (AVRational){1, 15360};
    assert(matches(a, b));
    // Another file's identical SPS must work regardless of allocation address.
    assert(a->extradata != b->extradata);
    b->extradata[3]++;
    assert(!matches(a, b));
    b->extradata[3]--;
    b->width = 1920;
    assert(!matches(a, b));
    b->width = a->width;
    b->color_range = AVCOL_RANGE_JPEG;
    assert(!matches(a, b));
    b->color_range = a->color_range;
    b->color_trc = AVCOL_TRC_SMPTE2084;
    assert(!matches(a, b));
    b->color_trc = a->color_trc;
    b->bits_per_raw_sample = 10;
    assert(!matches(a, b));
    b->bits_per_raw_sample = a->bits_per_raw_sample;
    b->skip_frame = AVDISCARD_NONKEY;
    assert(!matches(a, b));
    b->skip_frame = a->skip_frame;
    b->extradata_size = 0;
    assert(!matches(a, b));
    b->extradata_size = 4;
    assert(matches(a, b));
    struct mp_mediacodec_cache *cache = av_mallocz(sizeof(*cache));
    cache->decoder = a;
    cache->key = mp_mediacodec_key_new(a);
    mp_mediacodec_cache_clear(cache);
    assert(!cache->decoder && !cache->key);
    mp_mediacodec_cache_free(cache);
    avcodec_free_context(&b);
    return 0;
}
