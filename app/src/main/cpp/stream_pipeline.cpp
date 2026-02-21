#include "stream_pipeline.h"

#include <cerrno>
#include <cstring>
#include <unistd.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <poll.h>

#include <android/log.h>
#include <android/native_window.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>

#define LOG_TAG "StreamPipeline"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

StreamPipeline::StreamPipeline() = default;

StreamPipeline::~StreamPipeline() {
    stop();
}

bool StreamPipeline::start(ANativeWindow* window) {
    if (running_.load()) {
        LOGW("start() called while already running");
        return true;
    }

    if (!window) {
        LOGE("start() called with null window");
        return false;
    }

    if (!init_decoder(window)) {
        LOGE("Failed to initialize decoder");
        return false;
    }

    if (!create_and_bind_socket()) {
        shutdown_decoder();
        return false;
    }

    running_.store(true);
    udp_thread_ = std::thread(&StreamPipeline::udp_thread_func, this);
    decoder_thread_ = std::thread(&StreamPipeline::decoder_thread_func, this);

    LOGI("Pipeline started on port %d", UDP_PORT);
    return true;
}

void StreamPipeline::stop() {
    if (!running_.exchange(false)) return;

    // Close socket to unblock poll/recv
    close_socket();

    // Wake up decoder thread
    queue_cv_.notify_all();

    if (udp_thread_.joinable()) udp_thread_.join();
    if (decoder_thread_.joinable()) decoder_thread_.join();

    shutdown_decoder();

    // Clear the queue
    {
        std::lock_guard<std::mutex> lock(queue_mutex_);
        frame_queue_.clear();
    }

    LOGI("Pipeline stopped");
}

// --- Socket ---

bool StreamPipeline::create_and_bind_socket() {
    sock_fd_ = socket(AF_INET, SOCK_DGRAM, 0);
    if (sock_fd_ < 0) {
        LOGE("Failed to create socket: %s", strerror(errno));
        return false;
    }

    int rcvbuf = RECV_BUF_SIZE;
    if (setsockopt(sock_fd_, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof(rcvbuf)) < 0) {
        LOGW("Failed to set SO_RCVBUF: %s (non-fatal)", strerror(errno));
    }

    int reuse = 1;
    if (setsockopt(sock_fd_, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse)) < 0) {
        LOGW("Failed to set SO_REUSEADDR: %s (non-fatal)", strerror(errno));
    }

    struct sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(UDP_PORT);
    addr.sin_addr.s_addr = INADDR_ANY;

    if (bind(sock_fd_, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) < 0) {
        LOGE("Failed to bind socket to port %d: %s", UDP_PORT, strerror(errno));
        close_socket();
        return false;
    }

    return true;
}

void StreamPipeline::close_socket() {
    if (sock_fd_ >= 0) {
        close(sock_fd_);
        sock_fd_ = -1;
    }
}

// --- Frame Queue ---

void StreamPipeline::enqueue_frame(std::vector<uint8_t>&& frame, int64_t pts_us) {
    if (frame.empty()) return;

    std::lock_guard<std::mutex> lock(queue_mutex_);

    // Drop oldest if queue is full
    while (frame_queue_.size() >= MAX_QUEUE_DEPTH) {
        frame_queue_.pop_front();
        LOGW("Frame queue full, dropped oldest frame");
    }

    frame_queue_.push_back({std::move(frame), pts_us});
    queue_cv_.notify_one();
}

bool StreamPipeline::dequeue_frame(std::vector<uint8_t>& frame, int64_t& pts_us) {
    std::unique_lock<std::mutex> lock(queue_mutex_);
    queue_cv_.wait(lock, [this] {
        return !frame_queue_.empty() || !running_.load();
    });

    if (frame_queue_.empty()) return false;

    // Always take the newest frame, discard older ones to minimize latency
    auto& newest = frame_queue_.back();
    frame  = std::move(newest.data);
    pts_us = newest.pts_us;
    frame_queue_.clear();
    return true;
}

// --- UDP Thread ---

void StreamPipeline::udp_thread_func() {
    LOGI("UDP thread started");

    FrameAssembler assembler([this](std::vector<uint8_t>&& frame, int64_t pts_us) {
        enqueue_frame(std::move(frame), pts_us);
    });

    uint8_t buf[MAX_PACKET_SIZE];
    struct pollfd pfd{};
    pfd.fd = sock_fd_;
    pfd.events = POLLIN;

    while (running_.load()) {
        // Check for bad fd (socket closed during shutdown)
        if (sock_fd_ < 0) break;

        int ret = poll(&pfd, 1, POLL_TIMEOUT_MS);
        if (ret < 0) {
            if (errno == EINTR) continue;
            LOGE("poll() error: %s", strerror(errno));
            break;
        }
        if (ret == 0) continue;  // timeout, check running_ again

        if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
            LOGE("poll() reported socket error (revents=0x%x)", pfd.revents);
            break;
        }

        ssize_t n = recv(sock_fd_, buf, sizeof(buf), 0);
        if (n < 0) {
            if (errno == EINTR || errno == EAGAIN) continue;
            if (running_.load()) {
                LOGE("recv() error: %s", strerror(errno));
            }
            break;
        }
        if (n == 0) continue;  // empty datagram

        assembler.feed_packet(buf, static_cast<size_t>(n));
    }

    LOGI("UDP thread exiting");
}

// --- Decoder ---

bool StreamPipeline::init_decoder(ANativeWindow* window) {
    AMediaFormat* format = AMediaFormat_new();
    if (!format) {
        LOGE("Failed to allocate AMediaFormat");
        return false;
    }

    AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, "video/avc");
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_WIDTH, 1920);
    AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_HEIGHT, 1080);
    AMediaFormat_setInt32(format, "low-latency", 1);       // API 30+, ignored on older
    AMediaFormat_setInt32(format, "priority", 0);           // 0 = real-time priority
    AMediaFormat_setInt32(format, "operating-rate", 120);   // hint: decode as fast as possible

    codec_ = AMediaCodec_createDecoderByType("video/avc");
    if (!codec_) {
        LOGE("Failed to create AMediaCodec decoder");
        AMediaFormat_delete(format);
        return false;
    }

    media_status_t status = AMediaCodec_configure(codec_, format, window, nullptr, 0);
    AMediaFormat_delete(format);

    if (status != AMEDIA_OK) {
        LOGE("AMediaCodec_configure failed: %d", status);
        AMediaCodec_delete(codec_);
        codec_ = nullptr;
        return false;
    }

    status = AMediaCodec_start(codec_);
    if (status != AMEDIA_OK) {
        LOGE("AMediaCodec_start failed: %d", status);
        AMediaCodec_delete(codec_);
        codec_ = nullptr;
        return false;
    }

    LOGI("Decoder initialized");
    return true;
}

void StreamPipeline::shutdown_decoder() {
    if (!codec_) return;

    media_status_t status = AMediaCodec_stop(codec_);
    if (status != AMEDIA_OK) {
        LOGW("AMediaCodec_stop returned %d", status);
    }

    status = AMediaCodec_delete(codec_);
    if (status != AMEDIA_OK) {
        LOGW("AMediaCodec_delete returned %d", status);
    }

    codec_ = nullptr;
}

void StreamPipeline::drain_output() {
    if (!codec_) return;

    AMediaCodecBufferInfo info;
    for (;;) {
        ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(codec_, &info, 0);
        if (out_idx >= 0) {
            AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(out_idx), true);
        } else if (out_idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat* fmt = AMediaCodec_getOutputFormat(codec_);
            if (fmt) {
                int32_t w = 0, h = 0;
                AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_WIDTH, &w);
                AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_HEIGHT, &h);
                LOGI("Output format changed: %dx%d", w, h);
                AMediaFormat_delete(fmt);
            }
        } else {
            // AMEDIACODEC_INFO_TRY_AGAIN_LATER or error — stop draining
            break;
        }
    }
}

void StreamPipeline::drain_output_no_render() {
    if (!codec_) return;

    AMediaCodecBufferInfo info;
    for (;;) {
        ssize_t out_idx = AMediaCodec_dequeueOutputBuffer(codec_, &info, 0);
        if (out_idx >= 0) {
            AMediaCodec_releaseOutputBuffer(codec_, static_cast<size_t>(out_idx), false);
        } else {
            break;
        }
    }
}

void StreamPipeline::decoder_thread_func() {
    LOGI("Decoder thread started");

    while (running_.load()) {
        std::vector<uint8_t> frame;
        int64_t pts_us = 0;
        if (!dequeue_frame(frame, pts_us)) break;
        if (frame.empty()) continue;

        if (!codec_) {
            LOGE("Decoder codec is null, exiting decoder thread");
            break;
        }

        // Feed frame to decoder input
        ssize_t idx = AMediaCodec_dequeueInputBuffer(codec_, INPUT_TIMEOUT_US);
        if (idx >= 0) {
            size_t buf_size = 0;
            uint8_t* buf = AMediaCodec_getInputBuffer(codec_, static_cast<size_t>(idx), &buf_size);
            if (buf && buf_size >= frame.size()) {
                memcpy(buf, frame.data(), frame.size());
                media_status_t qstatus = AMediaCodec_queueInputBuffer(
                    codec_, static_cast<size_t>(idx), 0, frame.size(), pts_us, 0);
                if (qstatus != AMEDIA_OK) {
                    LOGW("queueInputBuffer failed: %d", qstatus);
                }
            } else if (buf) {
                // Buffer too small — queue empty to return it, drop this frame
                AMediaCodec_queueInputBuffer(codec_, static_cast<size_t>(idx), 0, 0, 0, 0);
                LOGW("Input buffer too small: %zu < %zu, frame dropped", buf_size, frame.size());
            } else {
                LOGW("getInputBuffer returned null for index %zd", idx);
            }
        }
        // Timeout (-1) is normal under load — frame stays in queue or gets replaced

        // Drain all available output buffers (non-blocking)
        drain_output();
    }

    // Drain remaining output without rendering (cleanup)
    drain_output_no_render();

    LOGI("Decoder thread exiting");
}
