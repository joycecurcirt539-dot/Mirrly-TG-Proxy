# Third-Party Notices and Acknowledgements

The `masquevpn` engine in Mirrly TG Proxy incorporates and adapts MIT-licensed MASQUE / Cloudflare WARP client, protocol, and transport code from:

1. **usque-app** by **GeorgeXie2333** (`https://github.com/GeorgeXie2333/usque-app`)
   - Copyright (c) 2026 GeorgeXie2333
   - License: MIT (`LICENSE`)
   - Acknowledgements: Deep gratitude to GeorgeXie2333 for engineering the production Rust MASQUE HTTP/3 + HTTP/2 CONNECT-IP engine, BoringSSL Chrome fingerprint extensions, Android SocketProtector lifecycle, TunReadSlab zero-copy slab pump, and thorough protocol reliability work.

2. **usque** by **Diniboy1123** (`https://github.com/Diniboy1123/usque`)
   - Copyright (c) 2025 Diniboy1123
   - License: MIT
   - Acknowledgements: Original reverse engineering and open-source MASQUE WARP implementation (RFC 9484 CONNECT-IP, P-256 enrollment and SPKI pinning).

3. **Vendored Patched Dependencies**
   - `quiche` 0.30.1 (Cloudflare) — BSD-2-Clause & BSD-3-Clause (with `third_party/quiche-0.30.1/USQUE-PATCH.md` PMTU/BBR3/PTO patches by GeorgeXie2333).
   - `boring-sys` 4.22.0 & BoringSSL — MIT / OpenSSL / ISC (with `third_party/boring-sys-4.22.0/USQUE-PATCH.md` Android NDK Windows-host & Chrome 155 fingerprint patches by GeorgeXie2333).
