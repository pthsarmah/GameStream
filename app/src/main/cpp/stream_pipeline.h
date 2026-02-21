#pragma once

#include <atomic>
#include <condition_variable>
#include <deque>
#include <mutex>
#include <thread>
#include <vector>

#include <android/native_window.h>
#include <media/NdkMediaCodec.h>

#include "frame_assembler.h"

class StreamPipeline {
public:
    StreamPipeline();
    ~StreamPipeline();

    StreamPipeline(const StreamPipeline&) = delete;
    StreamPipeline& operator=(const StreamPipeline&) = delete;

    // Returns true if pipeline started successfully, false on error.
    bool start(ANativeWindow* window);
    void stop();

private:
    void udp_thread_func();
    void decoder_thread_func();

    void enqueue_frame(std::vector<uint8_t>&& frame, int64_t pts_us);
    bool dequeue_frame(std::vector<uint8_t>& frame, int64_t& pts_us);

    bool init_decoder(ANativeWindow* window);
    void shutdown_decoder();
    bool create_and_bind_socket();
    void close_socket();
    void drain_output();
    void drain_output_no_render();

    static constexpr uint16_t UDP_PORT = 5400;
    static constexpr int RECV_BUF_SIZE = 256 * 1024;        // 256 KB
    static constexpr size_t MAX_QUEUE_DEPTH = 1;
    static constexpr int POLL_TIMEOUT_MS = 100;
    static constexpr int64_t INPUT_TIMEOUT_US = 5000;  // 5ms

    std::atomic<bool> running_{false};
    int sock_fd_ = -1;

    struct QueuedFrame {
        std::vector<uint8_t> data;
        int64_t pts_us;
    };

    // Frame queue
    std::mutex queue_mutex_;
    std::condition_variable queue_cv_;
    std::deque<QueuedFrame> frame_queue_;

    // Decoder
    AMediaCodec* codec_ = nullptr;

    // Threads
    std::thread udp_thread_;
    std::thread decoder_thread_;
};
