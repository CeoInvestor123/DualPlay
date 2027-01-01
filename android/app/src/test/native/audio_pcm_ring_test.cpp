// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include "audio-pcm-ring.h"
#include <cassert>
#include <cstdio>
#include <thread>
#include <array>
#include <vector>

int main()
{
    // A typical 10 ms stereo PCM packet is 1920 bytes. A 256-frame
    // callback consumes 1024; the remaining 896 must be readable immediately.
    AudioPcmRing<32768> ring;
    std::array<uint8_t,1920> input{}, output{};
    for(size_t i = 0; i < input.size(); ++i) input[i] = uint8_t(i * 7);
    assert(ring.Push(input.data(), input.size(), 4) == input.size());
    assert(ring.Pop(output.data(), 1024, 4) == 1024);
    assert(ring.Pop(output.data()+1024, 896, 4) == 896);
    assert(input == output);
    assert(ring.Pop(output.data(), 4, 4) == 0);

    // Full/empty, partial requests, whole-frame alignment, and storage wrap.
    AudioPcmRing<32> tiny;
    std::array<uint8_t,64> a{}, b{};
    for(size_t i = 0; i < a.size(); ++i) a[i] = uint8_t(i);
    assert(tiny.Push(a.data(), 31, 4) == 28);
    assert(tiny.Push(a.data()+28, 8, 4) == 4);
    assert(tiny.Push(a.data(), 4, 4) == 0);
    assert(tiny.Pop(b.data(), 20, 4) == 20);
    assert(tiny.Push(a.data()+32, 20, 4) == 20);
    assert(tiny.Pop(b.data()+20, 32, 4) == 32);
    for(size_t i = 0; i < 52; ++i) assert(a[i] == b[i]);
    assert(tiny.Pop(b.data(), 4, 4) == 0);
    assert(tiny.Push(a.data(), 3, 4) == 0);
    assert(tiny.Pop(b.data(), 3, 4) == 0);

    // Local stale-data discard keeps the newest complete PCM frames.
    assert(tiny.Push(a.data(), 24, 4) == 24);
    assert(tiny.Available(4) == 24);
    assert(tiny.Discard(13, 4) == 12);
    assert(tiny.Available(4) == 12);
    assert(tiny.Pop(b.data(), 32, 4) == 12);
    for(size_t i=0; i<12; ++i) assert(b[i] == a[i+12]);
    assert(tiny.Discard(100, 4) == 0);

    // Concurrent producer/consumer: arbitrary 4-byte aligned chunk sizes,
    // frequent ring wrap, and exact sequential content.
    AudioPcmRing<1024> concurrent;
    constexpr size_t frames = 200000;
    std::vector<uint32_t> received(frames);
    std::thread producer([&] {
        uint32_t block[113];
        size_t put = 0;
        while(put < frames) {
            size_t n = std::min(size_t(113), frames-put);
            for(size_t i=0;i<n;++i) block[i]=uint32_t(put+i);
            size_t wrote = concurrent.Push(reinterpret_cast<uint8_t *>(block), n*4, 4)/4;
            put += wrote;
            if(!wrote) std::this_thread::yield();
        }
    });
    size_t got=0;
    while(got < frames) {
        size_t n=std::min(size_t(67),frames-got);
        size_t read=concurrent.Pop(reinterpret_cast<uint8_t *>(received.data()+got), n*4,4)/4;
        got+=read;
        if(!read) std::this_thread::yield();
    }
    producer.join();
    for(size_t i=0;i<frames;++i) assert(received[i]==i);
    std::puts("PCM ring partial publication, alignment, wrap, and concurrent FIFO checks passed");
}
