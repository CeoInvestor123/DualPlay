// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>

// Single decoder producer, single real-time audio consumer. Unlike the old
// chunk FIFO, even a partial 1024-byte chunk becomes visible on the next Pop.
// Keep the existing physical capacity and never allocate/lock in the callback.
template<size_t Capacity>
class AudioPcmRing
{
    static_assert(Capacity > 0 && (Capacity & (Capacity - 1)) == 0, "power-of-two capacity");
    static_assert(Capacity < (uint64_t(1) << 31), "bounded unsigned index distance");
    std::atomic<uint32_t> read_pos {0};
    std::atomic<uint32_t> write_pos {0};
    uint8_t data[Capacity];

public:
    // Consumer only. Advance the read cursor without copying stale samples.
    size_t Available(size_t frame_bytes) const
    {
        if(!frame_bytes) return 0;
        auto read = read_pos.load(std::memory_order_relaxed);
        auto write = write_pos.load(std::memory_order_acquire);
        size_t n = size_t(uint32_t(write - read));
        return n - n % frame_bytes;
    }

    size_t Discard(size_t bytes, size_t frame_bytes)
    {
        size_t n = std::min(bytes, Available(frame_bytes));
        if(!frame_bytes) return 0;
        n -= n % frame_bytes;
        if(n) read_pos.store(read_pos.load(std::memory_order_relaxed) + uint32_t(n), std::memory_order_release);
        return n;
    }

    size_t Push(const uint8_t *src, size_t bytes, size_t frame_bytes)
    {
        if(!frame_bytes) return 0;
        uint32_t write = write_pos.load(std::memory_order_relaxed);
        uint32_t read = read_pos.load(std::memory_order_acquire);
        size_t n = std::min(bytes, Capacity - size_t(uint32_t(write - read)));
        n -= n % frame_bytes;
        if(!n) return 0;
        size_t at = write & (Capacity - 1);
        size_t first = std::min(n, Capacity - at);
        std::memcpy(data + at, src, first);
        if(n > first) std::memcpy(data, src + first, n - first);
        write_pos.store(write + uint32_t(n), std::memory_order_release);
        return n;
    }

    size_t Pop(uint8_t *dst, size_t bytes, size_t frame_bytes)
    {
        if(!frame_bytes) return 0;
        uint32_t read = read_pos.load(std::memory_order_relaxed);
        uint32_t write = write_pos.load(std::memory_order_acquire);
        size_t n = std::min(bytes, size_t(uint32_t(write - read)));
        n -= n % frame_bytes;
        if(!n) return 0;
        size_t at = read & (Capacity - 1);
        size_t first = std::min(n, Capacity - at);
        std::memcpy(dst, data + at, first);
        if(n > first) std::memcpy(dst + first, data, n - first);
        read_pos.store(read + uint32_t(n), std::memory_order_release);
        return n;
    }
};
