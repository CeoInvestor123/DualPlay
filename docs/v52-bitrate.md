# v52 bitrate test notes

Base: v51-test 87e69014644b1fd5854f2bfdde47f829f86ff9d3 (signed CI succeeded).
The supplied 97 s 1080p60 HEVC 5G NR session requested 2000 kbps, reported
1941 kbps encoder target, received 481 kbps average / 881 kbps peak, 0% loss,
0 lost frames, startup RTT 36 ms, OS downstream hint 8 Mbps. Old logic learned
2500 kbps. The updated launch replay with the stored history and learned value
requests 4500 kbps, bounded by a 6000 kbps hint-based budget (6500 in quality mode).
This is a probe, not a capacity guarantee. Configured home upload remains capped
at 70% (subject to inherited minimum request of 2000 kbps).

Native path: JNI copies profile.bitrate into connect_info; stream_connection
puts it in LaunchSpec.bwKbpsSent. Native congestion packets report genuine packet
counts every 200 ms. The console connection-quality target is read-only telemetry
in this client. The protobuf contains a DebugOption BITRATE/bitrate_change field,
but no confirmed retail console semantics or implementation in this path: do not
send speculative debug messages or fabricated congestion feedback.

Compare Auto balanced, quality-priority Auto and manual 6000 kbps on the same
1080p60 HEVC moving scene, same console/network, at least 90 seconds each.
Repeat LTE, NR/NSA and Wi-Fi and a cellular handover. Compare launch request,
console target, delivered p90/average, interval loss, dropped frames and latency.
Advisory recovery cannot directly change the current launch request. Low payload
can be quiet scene demand or encoder limiting; it is not a capacity ceiling.
