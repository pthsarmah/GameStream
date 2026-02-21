#pragma once

#include <cstdint>
#include <cstring>
#include <vector>
#include <unordered_map>
#include <functional>

struct PacketHeader {
    uint32_t frame_id;
    int64_t  pts_us;        // presentation timestamp in microseconds
    uint16_t chunk_index;
    uint16_t total_chunks;
};

static constexpr size_t HEADER_SIZE = 16;
static constexpr size_t MAX_PACKET_SIZE = 1500;
static constexpr uint16_t MAX_CHUNKS_PER_FRAME = 2048;  // ~2.8 MB max frame
static constexpr size_t MAX_PENDING_FRAMES = 4;

bool parse_header(const uint8_t* data, size_t len, PacketHeader& out);

struct PendingFrame {
    uint32_t frame_id;
    int64_t  pts_us;
    uint16_t total_chunks;
    uint16_t received_chunks;
    std::vector<std::vector<uint8_t>> chunks;

    PendingFrame() : frame_id(0), pts_us(0), total_chunks(0), received_chunks(0) {}
    PendingFrame(uint32_t id, uint16_t total, int64_t pts)
        : frame_id(id), pts_us(pts), total_chunks(total), received_chunks(0), chunks(total) {}

    bool is_complete() const {
        return total_chunks > 0 && received_chunks == total_chunks;
    }
};

class FrameAssembler {
public:
    using FrameCallback = std::function<void(std::vector<uint8_t>&&, int64_t pts_us)>;

    explicit FrameAssembler(FrameCallback callback);

    void feed_packet(const uint8_t* data, size_t len);

private:
    void assemble_and_deliver(PendingFrame& frame);
    void evict_stale_frames();

    FrameCallback callback_;
    std::unordered_map<uint32_t, PendingFrame> pending_;
    uint32_t latest_completed_frame_ = 0;
    bool has_completed_any_ = false;
};
