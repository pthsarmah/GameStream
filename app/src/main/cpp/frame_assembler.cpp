#include "frame_assembler.h"

#include <arpa/inet.h>
#include <android/log.h>

#define LOG_TAG "FrameAssembler"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

static constexpr uint32_t EVICT_THRESHOLD = 4;

bool parse_header(const uint8_t* data, size_t len, PacketHeader& out) {
    if (!data || len < HEADER_SIZE) return false;

    uint32_t raw_frame_id;
    uint64_t raw_pts_us;
    uint16_t raw_chunk_index;
    uint16_t raw_total_chunks;

    memcpy(&raw_frame_id,    data,      4);
    memcpy(&raw_pts_us,      data + 4,  8);
    memcpy(&raw_chunk_index, data + 12, 2);
    memcpy(&raw_total_chunks,data + 14, 2);

    out.frame_id     = ntohl(raw_frame_id);
    out.pts_us       = static_cast<int64_t>(be64toh(raw_pts_us));
    out.chunk_index  = ntohs(raw_chunk_index);
    out.total_chunks = ntohs(raw_total_chunks);
    return true;
}

FrameAssembler::FrameAssembler(FrameCallback callback)
    : callback_(std::move(callback)) {}

void FrameAssembler::feed_packet(const uint8_t* data, size_t len) {
    if (!data) return;

    PacketHeader hdr;
    if (!parse_header(data, len, hdr)) return;  // runt packet (<16 bytes)

    // Sanity checks
    if (hdr.total_chunks == 0 || hdr.chunk_index >= hdr.total_chunks) return;
    if (hdr.total_chunks > MAX_CHUNKS_PER_FRAME) return;  // reject absurdly large frames

    // Drop packets from frames older than the latest completed frame
    if (has_completed_any_ && hdr.frame_id <= latest_completed_frame_) return;

    const uint8_t* payload = data + HEADER_SIZE;
    size_t payload_len = len - HEADER_SIZE;

    auto it = pending_.find(hdr.frame_id);
    if (it == pending_.end()) {
        // Cap pending frames to prevent memory runaway
        if (pending_.size() >= MAX_PENDING_FRAMES) {
            evict_stale_frames();
            // If still at capacity, drop oldest pending frame
            if (pending_.size() >= MAX_PENDING_FRAMES) {
                uint32_t oldest_id = pending_.begin()->first;
                for (const auto& kv : pending_) {
                    if (kv.first < oldest_id) oldest_id = kv.first;
                }
                LOGW("Pending map full, force-evicting frame %u", oldest_id);
                pending_.erase(oldest_id);
            }
        }
        it = pending_.emplace(hdr.frame_id, PendingFrame(hdr.frame_id, hdr.total_chunks, hdr.pts_us)).first;
    }

    PendingFrame& frame = it->second;

    // Consistency: total_chunks must match across all packets of a frame
    if (frame.total_chunks != hdr.total_chunks) return;

    // Don't overwrite an already-received chunk
    if (!frame.chunks[hdr.chunk_index].empty()) return;

    frame.chunks[hdr.chunk_index].assign(payload, payload + payload_len);
    frame.received_chunks++;

    if (frame.is_complete()) {
        latest_completed_frame_ = hdr.frame_id;
        has_completed_any_ = true;
        assemble_and_deliver(frame);
        pending_.erase(hdr.frame_id);
        evict_stale_frames();
    }
}

void FrameAssembler::assemble_and_deliver(PendingFrame& frame) {
    size_t total_size = 0;
    for (const auto& chunk : frame.chunks) {
        total_size += chunk.size();
    }

    if (total_size == 0) return;

    std::vector<uint8_t> assembled;
    assembled.reserve(total_size);
    for (auto& chunk : frame.chunks) {
        assembled.insert(assembled.end(), chunk.begin(), chunk.end());
    }

    callback_(std::move(assembled), frame.pts_us);
}

void FrameAssembler::evict_stale_frames() {
    if (!has_completed_any_) return;

    auto it = pending_.begin();
    while (it != pending_.end()) {
        // Unsigned subtraction: if frame_id < latest_completed_frame_, the
        // difference wraps to a large value, which is >= EVICT_THRESHOLD.
        // This correctly evicts older frames even across uint32 wraparound.
        if (latest_completed_frame_ - it->first >= EVICT_THRESHOLD) {
            LOGW("Evicting incomplete frame %u (%u/%u chunks)",
                 it->first, it->second.received_chunks, it->second.total_chunks);
            it = pending_.erase(it);
        } else {
            ++it;
        }
    }
}
