# By Moon VPN (Android / Jetpack Compose)

Native Kotlin and Jetpack Compose Android rewrite of the By Moon VPN client with an integrated Trojan-over-TLS-WebSocket TUN engine.

## Features
- **Brand & Profile UI**: Midnight navy Material 3 RTL interface (`ByMoonVpnTheme`) displaying the `عرض يوتيوب` profile, live connection duration, and upload/download telemetry.
- **Bundled Profile Parser (`ConfigManager`)**: Parses `app/src/main/assets/profile.json` for Trojan, TLS SNI, and WebSocket transport metadata, viewable via the expandable profile details card.
- **Trojan/WebSocket + TUN Engine (`MoonVpnService`, `TunPacketEngine`, `TrojanWebSocketClient`)**: Requests Android `VpnService` authorization, verifies TLS+SNI+WebSocket `101 Switching Protocols` handshakes on protected sockets, establishes the TUN interface, and tunnels IPv4 TCP and UDP/DNS traffic over Trojan framing.

## Build
- Standard Android Gradle Kotlin DSL (`compileSdk = 36`, `minSdk = 23`, Jetpack Compose + Material 3).

## Video streaming fixes (Facebook / Instagram stutter)
- TCP engine now honours the client's real receive window (window scaling echoed in SYN-ACK, zero-window handled with probes) instead of a fixed 48 KB clamp that over-ran small windows and caused 250 ms stalls.
- Added an RTO ticker so lost tail segments are retransmitted instead of freezing the stream.
- QUIC (UDP 80/443) is rejected instantly with ICMP port-unreachable so apps fall back to TCP without timeouts.
- `TransportPool` keeps pre-handshaked TLS/WebSocket tunnels ready, so Facebook/Instagram's many short parallel connections start instantly.
- TUN MTU raised to 1500 (MSS 1460) for fewer packets per second.
