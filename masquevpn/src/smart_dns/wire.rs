//! Zero-bloat L3 IPv4/IPv6 + UDP/TCP DNS wire parser, synthesizer, checksum
//! engine, and bidirectional fast-path DNS NAT.

use std::collections::VecDeque;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use bytes::{Bytes, BytesMut};

use super::{CF_TUNNEL_DNS_V4, CF_TUNNEL_DNS_V6, SmartDnsConfig, VIRTUAL_DNS_V4, VIRTUAL_DNS_V6};

pub const QTYPE_A: u16 = 1;
pub const QTYPE_AAAA: u16 = 28;
pub const QTYPE_SVCB: u16 = 64;
pub const QTYPE_HTTPS: u16 = 65;

const DNS_PORT: u16 = 53;
const DOT_PORT: u16 = 853;
const MAX_NAT_ENTRIES: usize = 512;
const NAT_ENTRY_TTL: Duration = Duration::from_secs(30);

#[derive(Debug, Clone)]
pub struct DnsQueryPacket {
    pub client_ip: IpAddr,
    pub client_port: u16,
    pub server_ip: IpAddr,
    pub server_port: u16,
    pub txid: u16,
    pub qname: String,
    pub qtype: u16,
    pub qclass: u16,
    pub question_end: usize,
    pub route: super::DnsRouteDecision,
    pub wire_query: Vec<u8>,
}

pub enum OutboundDnsAction {
    PassThrough(BytesMut),
    DropSilently,
    FastNatForward(BytesMut),
    ImmediateTunReply(Bytes),
    ResolveViaSmartDns(DnsQueryPacket),
}

#[derive(Debug, Clone, Copy)]
struct NatEntry {
    client_port: u16,
    txid: Option<u16>,
    is_ipv6: bool,
    created: Instant,
}

/// Bounded ring table mapping fast-NATted `(client_port, txid)` queries back to
/// the virtual TUN DNS IP (`192.0.2.3` / `fd00:ec3a:53::1`).
#[derive(Default)]
pub struct FastDnsNatTable {
    entries: Mutex<VecDeque<NatEntry>>,
}

impl FastDnsNatTable {
    pub fn new() -> Self {
        Self {
            entries: Mutex::new(VecDeque::with_capacity(MAX_NAT_ENTRIES)),
        }
    }

    fn record(&self, client_port: u16, txid: Option<u16>, is_ipv6: bool) {
        let now = Instant::now();
        if let Ok(mut guard) = self.entries.lock() {
            while let Some(front) = guard.front() {
                if now.duration_since(front.created) > NAT_ENTRY_TTL || guard.len() >= MAX_NAT_ENTRIES
                {
                    guard.pop_front();
                } else {
                    break;
                }
            }
            guard.push_back(NatEntry {
                client_port,
                txid,
                is_ipv6,
                created: now,
            });
        }
    }

    fn lookup(&self, client_port: u16, txid: Option<u16>, is_ipv6: bool) -> bool {
        let now = Instant::now();
        let Ok(mut guard) = self.entries.lock() else {
            return false;
        };
        if let Some(pos) = guard.iter().rposition(|entry| {
            entry.is_ipv6 == is_ipv6
                && entry.client_port == client_port
                && now.duration_since(entry.created) <= NAT_ENTRY_TTL
                && match (entry.txid, txid) {
                    (Some(a), Some(b)) => a == b,
                    (None, None) => true,
                    _ => false,
                }
        }) {
            if txid.is_some() {
                guard.remove(pos);
            }
            true
        } else {
            false
        }
    }
}

/// Classifies an outbound L3 packet read from Android TUN.
pub fn inspect_outbound_packet(
    mut packet: BytesMut,
    config: &SmartDnsConfig,
    nat: &FastDnsNatTable,
) -> OutboundDnsAction {
    if !config.mode.uses_virtual_tun_dns() || packet.len() < 20 {
        return OutboundDnsAction::PassThrough(packet);
    }

    match packet[0] >> 4 {
        4 => inspect_outbound_ipv4(packet, config, nat),
        6 => inspect_outbound_ipv6(&mut packet, config, nat)
            .unwrap_or_else(|| OutboundDnsAction::PassThrough(packet)),
        _ => OutboundDnsAction::PassThrough(packet),
    }
}

fn inspect_outbound_ipv4(
    mut packet: BytesMut,
    config: &SmartDnsConfig,
    nat: &FastDnsNatTable,
) -> OutboundDnsAction {
    let ihl = usize::from(packet[0] & 0x0f) * 4;
    if ihl < 20 || packet.len() < ihl + 8 {
        return OutboundDnsAction::PassThrough(packet);
    }
    let flags_frag = u16::from_be_bytes([packet[6], packet[7]]);
    if (flags_frag & 0x3fff) != 0 {
        return OutboundDnsAction::PassThrough(packet);
    }
    let proto = packet[9];
    let src_ip = Ipv4Addr::new(packet[12], packet[13], packet[14], packet[15]);
    let dst_ip = Ipv4Addr::new(packet[16], packet[17], packet[18], packet[19]);
    let src_port = u16::from_be_bytes([packet[ihl], packet[ihl + 1]]);
    let dst_port = u16::from_be_bytes([packet[ihl + 2], packet[ihl + 3]]);

    // Silently drop Private DNS DoT probes to virtual 192.0.2.3:853 (never send TCP RST!)
    if dst_ip == VIRTUAL_DNS_V4 && dst_port == DOT_PORT {
        return OutboundDnsAction::DropSilently;
    }

    // Fast-NAT rare TCP/53 retries sent to virtual 192.0.2.3:53 -> 1.1.1.1:53
    if proto == 6 && dst_ip == VIRTUAL_DNS_V4 && dst_port == DNS_PORT && packet.len() >= ihl + 20 {
        nat.record(src_port, None, false);
        rewrite_ipv4_dst_in_place(&mut packet, ihl, CF_TUNNEL_DNS_V4);
        return OutboundDnsAction::FastNatForward(packet);
    }

    if proto != 17 || dst_port != DNS_PORT {
        return OutboundDnsAction::PassThrough(packet);
    }

    let udp_len = usize::from(u16::from_be_bytes([packet[ihl + 4], packet[ihl + 5]]));
    if udp_len < 8 + 12 || packet.len() < ihl + udp_len {
        return OutboundDnsAction::PassThrough(packet);
    }
    let dns_payload = &packet[ihl + 8..ihl + udp_len];
    let Some(parsed) = parse_dns_question(dns_payload) else {
        if dst_ip == VIRTUAL_DNS_V4 {
            let txid = u16::from_be_bytes([dns_payload[0], dns_payload[1]]);
            nat.record(src_port, Some(txid), false);
            rewrite_ipv4_dst_in_place(&mut packet, ihl, CF_TUNNEL_DNS_V4);
            return OutboundDnsAction::FastNatForward(packet);
        }
        return OutboundDnsAction::PassThrough(packet);
    };

    // Block RFC 9462 DDR (_dns.resolver.arpa) and browser DoH bootstrap/canary
    // domains BEFORE Fast-NAT so Android netd & Chrome never upgrade 192.0.2.3
    // to encrypted DoH at 1.1.1.1:443 and bypass selective category routing.
    if super::is_doh_canary_or_bootstrap(&parsed.qname)
        && let Some(nxdomain) = build_nxdomain_response(dns_payload, parsed.question_end)
    {
        let reply = build_udp_ip_packet(
            IpAddr::V4(dst_ip),
            dst_port,
            IpAddr::V4(src_ip),
            src_port,
            &nxdomain,
        );
        return OutboundDnsAction::ImmediateTunReply(Bytes::from(reply));
    }

    let route = config.resolve_route(&parsed.qname);
    if !route.is_smart() {
        if dst_ip == VIRTUAL_DNS_V4 {
            nat.record(src_port, Some(parsed.txid), false);
            rewrite_ipv4_dst_in_place(&mut packet, ihl, CF_TUNNEL_DNS_V4);
            return OutboundDnsAction::FastNatForward(packet);
        }
        return OutboundDnsAction::PassThrough(packet);
    }

    // Suppress HTTPS/SVCB (ECH & QUIC h3 hints) and AAAA on SNI-proxied domains
    if config.suppresses_svcb_and_aaaa(&parsed.qname)
        && matches!(parsed.qtype, QTYPE_HTTPS | QTYPE_SVCB | QTYPE_AAAA)
        && let Some(nodata) = build_nodata_response(dns_payload, parsed.question_end)
    {
        let reply = build_udp_ip_packet(
            IpAddr::V4(dst_ip),
            dst_port,
            IpAddr::V4(src_ip),
            src_port,
            &nodata,
        );
        return OutboundDnsAction::ImmediateTunReply(Bytes::from(reply));
    }

    OutboundDnsAction::ResolveViaSmartDns(DnsQueryPacket {
        client_ip: IpAddr::V4(src_ip),
        client_port: src_port,
        server_ip: IpAddr::V4(dst_ip),
        server_port: dst_port,
        txid: parsed.txid,
        qname: parsed.qname,
        qtype: parsed.qtype,
        qclass: parsed.qclass,
        question_end: parsed.question_end,
        route,
        wire_query: dns_payload.to_vec(),
    })
}

fn inspect_outbound_ipv6(
    packet: &mut BytesMut,
    config: &SmartDnsConfig,
    nat: &FastDnsNatTable,
) -> Option<OutboundDnsAction> {
    if packet.len() < 48 {
        return None;
    }
    let next_header = packet[6];
    let src_ip = Ipv6Addr::from(<[u8; 16]>::try_from(&packet[8..24]).ok()?);
    let dst_ip = Ipv6Addr::from(<[u8; 16]>::try_from(&packet[24..40]).ok()?);
    let src_port = u16::from_be_bytes([packet[40], packet[41]]);
    let dst_port = u16::from_be_bytes([packet[42], packet[43]]);

    if dst_ip == VIRTUAL_DNS_V6 && dst_port == DOT_PORT {
        return Some(OutboundDnsAction::DropSilently);
    }

    if next_header == 6 && dst_ip == VIRTUAL_DNS_V6 && dst_port == DNS_PORT && packet.len() >= 60 {
        nat.record(src_port, None, true);
        let mut cloned = packet.split();
        rewrite_ipv6_dst_in_place(&mut cloned, CF_TUNNEL_DNS_V6);
        return Some(OutboundDnsAction::FastNatForward(cloned));
    }

    if next_header != 17 || dst_port != DNS_PORT {
        return None;
    }

    let udp_len = usize::from(u16::from_be_bytes([packet[44], packet[45]]));
    if udp_len < 8 + 12 || packet.len() < 40 + udp_len {
        return None;
    }
    let dns_payload = &packet[48..40 + udp_len];
    let Some(parsed) = parse_dns_question(dns_payload) else {
        if dst_ip == VIRTUAL_DNS_V6 {
            let txid = u16::from_be_bytes([dns_payload[0], dns_payload[1]]);
            nat.record(src_port, Some(txid), true);
            let mut cloned = packet.split();
            rewrite_ipv6_dst_in_place(&mut cloned, CF_TUNNEL_DNS_V6);
            return Some(OutboundDnsAction::FastNatForward(cloned));
        }
        return None;
    };

    if super::is_doh_canary_or_bootstrap(&parsed.qname)
        && let Some(nxdomain) = build_nxdomain_response(dns_payload, parsed.question_end)
    {
        let reply = build_udp_ip_packet(
            IpAddr::V6(dst_ip),
            dst_port,
            IpAddr::V6(src_ip),
            src_port,
            &nxdomain,
        );
        return Some(OutboundDnsAction::ImmediateTunReply(Bytes::from(reply)));
    }

    let route = config.resolve_route(&parsed.qname);
    if !route.is_smart() {
        if dst_ip == VIRTUAL_DNS_V6 {
            nat.record(src_port, Some(parsed.txid), true);
            let mut cloned = packet.split();
            rewrite_ipv6_dst_in_place(&mut cloned, CF_TUNNEL_DNS_V6);
            return Some(OutboundDnsAction::FastNatForward(cloned));
        }
        return None;
    }

    if config.suppresses_svcb_and_aaaa(&parsed.qname)
        && matches!(parsed.qtype, QTYPE_HTTPS | QTYPE_SVCB | QTYPE_AAAA)
        && let Some(nodata) = build_nodata_response(dns_payload, parsed.question_end)
    {
        let reply = build_udp_ip_packet(
            IpAddr::V6(dst_ip),
            dst_port,
            IpAddr::V6(src_ip),
            src_port,
            &nodata,
        );
        return Some(OutboundDnsAction::ImmediateTunReply(Bytes::from(reply)));
    }

    Some(OutboundDnsAction::ResolveViaSmartDns(DnsQueryPacket {
        client_ip: IpAddr::V6(src_ip),
        client_port: src_port,
        server_ip: IpAddr::V6(dst_ip),
        server_port: dst_port,
        txid: parsed.txid,
        qname: parsed.qname,
        qtype: parsed.qtype,
        qclass: parsed.qclass,
        question_end: parsed.question_end,
        route,
        wire_query: dns_payload.to_vec(),
    }))
}

/// Rewrites inbound fast-NAT responses from `1.1.1.1:53` / `2606:4700:4700::1111:53`
/// back to `192.0.2.3:53` / `fd00:ec3a:53::1:53` when matched in `FastDnsNatTable`.
pub fn maybe_rewrite_inbound_fast_nat(packet: Bytes, nat: &FastDnsNatTable) -> Bytes {
    if packet.len() < 28 {
        return packet;
    }
    match packet[0] >> 4 {
        4 => {
            let ihl = usize::from(packet[0] & 0x0f) * 4;
            if ihl < 20 || packet.len() < ihl + 8 {
                return packet;
            }
            let src_ip = Ipv4Addr::new(packet[12], packet[13], packet[14], packet[15]);
            if src_ip != CF_TUNNEL_DNS_V4 {
                return packet;
            }
            let proto = packet[9];
            let src_port = u16::from_be_bytes([packet[ihl], packet[ihl + 1]]);
            if src_port != DNS_PORT {
                return packet;
            }
            let dst_port = u16::from_be_bytes([packet[ihl + 2], packet[ihl + 3]]);
            let txid = if proto == 17 && packet.len() >= ihl + 10 {
                Some(u16::from_be_bytes([packet[ihl + 8], packet[ihl + 9]]))
            } else if proto == 6 {
                None
            } else {
                return packet;
            };
            if !nat.lookup(dst_port, txid, false) {
                return packet;
            }
            let mut buf = BytesMut::from(packet.as_ref());
            rewrite_ipv4_src_in_place(&mut buf, ihl, VIRTUAL_DNS_V4);
            buf.freeze()
        }
        6 => {
            if packet.len() < 48 {
                return packet;
            }
            let Ok(src_bytes) = <[u8; 16]>::try_from(&packet[8..24]) else {
                return packet;
            };
            if Ipv6Addr::from(src_bytes) != CF_TUNNEL_DNS_V6 {
                return packet;
            }
            let next_header = packet[6];
            let src_port = u16::from_be_bytes([packet[40], packet[41]]);
            if src_port != DNS_PORT {
                return packet;
            }
            let dst_port = u16::from_be_bytes([packet[42], packet[43]]);
            let txid = if next_header == 17 && packet.len() >= 50 {
                Some(u16::from_be_bytes([packet[48], packet[49]]))
            } else if next_header == 6 {
                None
            } else {
                return packet;
            };
            if !nat.lookup(dst_port, txid, true) {
                return packet;
            }
            let mut buf = BytesMut::from(packet.as_ref());
            rewrite_ipv6_src_in_place(&mut buf, VIRTUAL_DNS_V6);
            buf.freeze()
        }
        _ => packet,
    }
}

#[derive(Debug, Clone)]
pub struct ParsedQuestion {
    pub txid: u16,
    pub qname: String,
    pub qtype: u16,
    pub qclass: u16,
    pub question_end: usize,
}

pub fn parse_dns_question(payload: &[u8]) -> Option<ParsedQuestion> {
    if payload.len() < 12 || payload.len() > 4096 {
        return None;
    }
    let txid = u16::from_be_bytes([payload[0], payload[1]]);
    let flags = u16::from_be_bytes([payload[2], payload[3]]);
    // QR must be 0 (query) and OPCODE must be 0 (standard query)
    if (flags & 0xf800) != 0 {
        return None;
    }
    let qdcount = u16::from_be_bytes([payload[4], payload[5]]);
    if qdcount == 0 {
        return None;
    }

    let (qname, offset) = read_dns_name(payload, 12)?;
    if offset + 4 > payload.len() {
        return None;
    }
    let qtype = u16::from_be_bytes([payload[offset], payload[offset + 1]]);
    let qclass = u16::from_be_bytes([payload[offset + 2], payload[offset + 3]]);
    Some(ParsedQuestion {
        txid,
        qname,
        qtype,
        qclass,
        question_end: offset + 4,
    })
}

fn read_dns_name(packet: &[u8], mut offset: usize) -> Option<(String, usize)> {
    let mut labels = Vec::new();
    let mut end_offset = None;
    let mut jumps = 0usize;
    let mut total_len = 0usize;

    loop {
        if offset >= packet.len() {
            return None;
        }
        let len = packet[offset];
        if len == 0 {
            if end_offset.is_none() {
                end_offset = Some(offset + 1);
            }
            break;
        }
        if (len & 0xc0) == 0xc0 {
            if offset + 1 >= packet.len() || jumps >= 16 {
                return None;
            }
            if end_offset.is_none() {
                end_offset = Some(offset + 2);
            }
            let ptr = usize::from(u16::from_be_bytes([len & 0x3f, packet[offset + 1]]));
            if ptr >= packet.len() {
                return None;
            }
            offset = ptr;
            jumps += 1;
            continue;
        }
        if (len & 0xc0) != 0 {
            return None;
        }
        let label_len = usize::from(len);
        offset += 1;
        if offset + label_len > packet.len() {
            return None;
        }
        total_len += label_len + 1;
        if total_len > 255 {
            return None;
        }
        let label = std::str::from_utf8(&packet[offset..offset + label_len]).ok()?;
        labels.push(label.to_ascii_lowercase());
        offset += label_len;
    }

    Some((labels.join("."), end_offset?))
}

fn skip_dns_name(packet: &[u8], mut offset: usize) -> Option<usize> {
    let mut steps = 0usize;
    loop {
        if offset >= packet.len() || steps > 128 {
            return None;
        }
        let len = packet[offset];
        if len == 0 {
            return Some(offset + 1);
        }
        if (len & 0xc0) == 0xc0 {
            return if offset + 2 <= packet.len() {
                Some(offset + 2)
            } else {
                None
            };
        }
        if (len & 0xc0) != 0 {
            return None;
        }
        offset += 1 + usize::from(len);
        steps += 1;
    }
}

/// Builds a synthetic RFC 1035 `NOERROR` empty answer (`ANCOUNT = 0`) so Chrome /
/// Android immediately falls back from `HTTPS/ECH` (`QTYPE=65`) or `AAAA` (`QTYPE=28`)
/// to clean IPv4 `A` records without triggering DNS errors.
pub fn build_nodata_response(query: &[u8], question_end: usize) -> Option<Vec<u8>> {
    build_empty_dns_response(query, question_end, 0)
}

/// Builds a synthetic RFC 1035 `NXDOMAIN` (`RCODE = 3`) response used to silence
/// RFC 9462 DDR (`_dns.resolver.arpa`) and browser DoH canaries (`use-application-dns.net`).
pub fn build_nxdomain_response(query: &[u8], question_end: usize) -> Option<Vec<u8>> {
    build_empty_dns_response(query, question_end, 3)
}

fn build_empty_dns_response(query: &[u8], question_end: usize, rcode: u8) -> Option<Vec<u8>> {
    if query.len() < question_end || question_end < 16 {
        return None;
    }
    let rd = query[2] & 0x01;
    let mut out = Vec::with_capacity(question_end);
    out.extend_from_slice(&query[0..2]); // TXID
    out.push(0x81 | rd); // QR=1, OPCODE=0, AA=0, TC=0, RD=copied
    out.push(0x80 | (rcode & 0x0f)); // RA=1, Z=0, RCODE
    out.extend_from_slice(&1u16.to_be_bytes()); // QDCOUNT=1
    out.extend_from_slice(&0u16.to_be_bytes()); // ANCOUNT=0
    out.extend_from_slice(&0u16.to_be_bytes()); // NSCOUNT=0
    out.extend_from_slice(&0u16.to_be_bytes()); // ARCOUNT=0
    out.extend_from_slice(&query[12..question_end]);
    Some(out)
}

#[derive(Debug)]
pub struct ValidatedDnsResponse {
    pub wire: Vec<u8>,
    pub ttl: Duration,
    pub rcode: u8,
    pub has_ip_answer: bool,
}

/// Validates a DNS wire response from a Smart DNS upstream, rejects bogon /
/// private LAN IP answers (DNS-rebinding defense), extracts cache TTL, and
/// sets the caller's `txid`.
pub fn validate_and_rewrite_response(
    response: &[u8],
    request_txid: u16,
) -> Result<ValidatedDnsResponse, &'static str> {
    if response.len() < 12 || response.len() > 4096 {
        return Err("DNS response length out of bounds");
    }
    let flags = u16::from_be_bytes([response[2], response[3]]);
    if (flags & 0x8000) == 0 {
        return Err("DNS packet is not a response");
    }
    let rcode = (flags & 0x000f) as u8;
    // SERVFAIL (2) or REFUSED (5) should trigger upstream failover rather than be returned
    if matches!(rcode, 2 | 4 | 5) {
        return Err("upstream returned SERVFAIL/REFUSED/NOTIMP");
    }

    let qdcount = u16::from_be_bytes([response[4], response[5]]);
    let ancount = u16::from_be_bytes([response[6], response[7]]);

    let mut offset = 12usize;
    for _ in 0..qdcount {
        offset = skip_dns_name(response, offset).ok_or("malformed question name")?;
        if offset + 4 > response.len() {
            return Err("truncated question section");
        }
        offset += 4;
    }

    let mut min_ttl: Option<u32> = None;
    let mut has_ip_answer = false;

    for _ in 0..ancount {
        offset = skip_dns_name(response, offset).ok_or("malformed answer name")?;
        if offset + 10 > response.len() {
            return Err("truncated resource record header");
        }
        let rtype = u16::from_be_bytes([response[offset], response[offset + 1]]);
        let ttl = u32::from_be_bytes([
            response[offset + 4],
            response[offset + 5],
            response[offset + 6],
            response[offset + 7],
        ]);
        let rdlen = usize::from(u16::from_be_bytes([response[offset + 8], response[offset + 9]]));
        offset += 10;
        if offset + rdlen > response.len() {
            return Err("truncated resource record rdata");
        }
        let rdata = &response[offset..offset + rdlen];
        match rtype {
            QTYPE_A if rdlen == 4 => {
                let ip = Ipv4Addr::new(rdata[0], rdata[1], rdata[2], rdata[3]);
                if !is_publicly_routable_ipv4(ip) {
                    return Err("rejected bogon/private IPv4 in Smart DNS answer");
                }
                has_ip_answer = true;
            }
            QTYPE_AAAA if rdlen == 16 => {
                let octets = <[u8; 16]>::try_from(rdata).map_err(|_| "bad AAAA rdata")?;
                let ip = Ipv6Addr::from(octets);
                if !is_publicly_routable_ipv6(ip) {
                    return Err("rejected bogon/private IPv6 in Smart DNS answer");
                }
                has_ip_answer = true;
            }
            _ => {}
        }
        min_ttl = Some(min_ttl.map_or(ttl, |cur| cur.min(ttl)));
        offset += rdlen;
    }

    let ttl = if ancount > 0 {
        Duration::from_secs(u64::from(min_ttl.unwrap_or(60).clamp(30, 1800)))
    } else {
        Duration::from_secs(5)
    };

    let mut wire = response.to_vec();
    wire[0..2].copy_from_slice(&request_txid.to_be_bytes());
    Ok(ValidatedDnsResponse {
        wire,
        ttl,
        rcode,
        has_ip_answer,
    })
}

pub fn is_publicly_routable_ipv4(ip: Ipv4Addr) -> bool {
    let o = ip.octets();
    !ip.is_unspecified()
        && !ip.is_loopback()
        && !ip.is_private()
        && !ip.is_link_local()
        && !ip.is_multicast()
        && !ip.is_broadcast()
        // Reject CGNAT 100.64.0.0/10 and 0.0.0.0/8
        && o[0] != 0
        && !(o[0] == 100 && (o[1] & 0xc0) == 64)
}

pub fn is_publicly_routable_ipv6(ip: Ipv6Addr) -> bool {
    let seg = ip.segments();
    !ip.is_unspecified()
        && !ip.is_loopback()
        && !ip.is_multicast()
        && (seg[0] & 0xffc0) != 0xfe80 // link-local
        && (seg[0] & 0xfe00) != 0xfc00 // ULA
        && ip.to_ipv4_mapped().is_none()
}

/// Builds a minimal RFC 1035 `A` query (`txid`, `RD=1`) for internal upstream
/// bootstrap and health-checking.
pub fn build_a_query(domain: &str, txid: u16) -> Option<Vec<u8>> {
    let clean = domain.trim().trim_end_matches('.');
    if clean.is_empty() || clean.len() > 253 {
        return None;
    }
    let mut buf = Vec::with_capacity(64);
    buf.extend_from_slice(&txid.to_be_bytes());
    buf.extend_from_slice(&0x0100u16.to_be_bytes()); // RD=1
    buf.extend_from_slice(&1u16.to_be_bytes()); // QDCOUNT=1
    buf.extend_from_slice(&0u16.to_be_bytes());
    buf.extend_from_slice(&0u16.to_be_bytes());
    buf.extend_from_slice(&0u16.to_be_bytes());
    for label in clean.split('.') {
        if label.is_empty() || label.len() > 63 {
            return None;
        }
        buf.push(label.len() as u8);
        buf.extend_from_slice(label.as_bytes());
    }
    buf.push(0);
    buf.extend_from_slice(&QTYPE_A.to_be_bytes());
    buf.extend_from_slice(&1u16.to_be_bytes()); // QCLASS=IN
    Some(buf)
}

pub fn extract_ipv4_answers(response: &[u8]) -> Vec<Ipv4Addr> {
    if response.len() < 12 {
        return Vec::new();
    }
    let qdcount = u16::from_be_bytes([response[4], response[5]]);
    let ancount = u16::from_be_bytes([response[6], response[7]]);
    let mut offset = 12usize;
    for _ in 0..qdcount {
        let Some(next) = skip_dns_name(response, offset) else {
            return Vec::new();
        };
        if next + 4 > response.len() {
            return Vec::new();
        }
        offset = next + 4;
    }
    let mut ips = Vec::new();
    for _ in 0..ancount {
        let Some(next) = skip_dns_name(response, offset) else {
            break;
        };
        if next + 10 > response.len() {
            break;
        }
        let rtype = u16::from_be_bytes([response[next], response[next + 1]]);
        let rdlen = usize::from(u16::from_be_bytes([response[next + 8], response[next + 9]]));
        offset = next + 10;
        if offset + rdlen > response.len() {
            break;
        }
        if rtype == QTYPE_A && rdlen == 4 {
            let ip = Ipv4Addr::new(
                response[offset],
                response[offset + 1],
                response[offset + 2],
                response[offset + 3],
            );
            if is_publicly_routable_ipv4(ip) && !ips.contains(&ip) {
                ips.push(ip);
            }
        }
        offset += rdlen;
    }
    ips
}

/// Constructs a complete L3 IPv4 or IPv6 UDP packet ready to be written to TUN
/// or sent into the MASQUE tunnel.
pub fn build_udp_ip_packet(
    src_ip: IpAddr,
    src_port: u16,
    dst_ip: IpAddr,
    dst_port: u16,
    payload: &[u8],
) -> Vec<u8> {
    match (src_ip, dst_ip) {
        (IpAddr::V4(src), IpAddr::V4(dst)) => {
            let udp_len = (8 + payload.len()) as u16;
            let total_len = (20 + 8 + payload.len()) as u16;
            let mut pkt = Vec::with_capacity(usize::from(total_len));
            pkt.push(0x45);
            pkt.push(0x00);
            pkt.extend_from_slice(&total_len.to_be_bytes());
            pkt.extend_from_slice(&0u16.to_be_bytes());
            pkt.extend_from_slice(&0x4000u16.to_be_bytes()); // DF
            pkt.push(64);
            pkt.push(17); // UDP
            pkt.extend_from_slice(&0u16.to_be_bytes()); // header checksum placeholder
            pkt.extend_from_slice(&src.octets());
            pkt.extend_from_slice(&dst.octets());

            let ip_csum = ipv4_header_checksum(&pkt[0..20]);
            pkt[10..12].copy_from_slice(&ip_csum.to_be_bytes());

            pkt.extend_from_slice(&src_port.to_be_bytes());
            pkt.extend_from_slice(&dst_port.to_be_bytes());
            pkt.extend_from_slice(&udp_len.to_be_bytes());
            pkt.extend_from_slice(&0u16.to_be_bytes()); // UDP checksum placeholder
            pkt.extend_from_slice(payload);

            let udp_csum = transport_checksum_v4(src, dst, 17, &pkt[20..]);
            let udp_csum = if udp_csum == 0 { 0xffff } else { udp_csum };
            pkt[26..28].copy_from_slice(&udp_csum.to_be_bytes());
            pkt
        }
        (IpAddr::V6(src), IpAddr::V6(dst)) => {
            let udp_len = (8 + payload.len()) as u16;
            let mut pkt = Vec::with_capacity(40 + usize::from(udp_len));
            pkt.extend_from_slice(&[0x60, 0x00, 0x00, 0x00]);
            pkt.extend_from_slice(&udp_len.to_be_bytes());
            pkt.push(17); // UDP
            pkt.push(64); // hop limit
            pkt.extend_from_slice(&src.octets());
            pkt.extend_from_slice(&dst.octets());

            pkt.extend_from_slice(&src_port.to_be_bytes());
            pkt.extend_from_slice(&dst_port.to_be_bytes());
            pkt.extend_from_slice(&udp_len.to_be_bytes());
            pkt.extend_from_slice(&0u16.to_be_bytes());
            pkt.extend_from_slice(payload);

            let udp_csum = transport_checksum_v6(src, dst, 17, &pkt[40..]);
            let udp_csum = if udp_csum == 0 { 0xffff } else { udp_csum };
            pkt[46..48].copy_from_slice(&udp_csum.to_be_bytes());
            pkt
        }
        _ => Vec::new(),
    }
}

fn rewrite_ipv4_dst_in_place(packet: &mut [u8], ihl: usize, new_dst: Ipv4Addr) {
    let src = Ipv4Addr::new(packet[12], packet[13], packet[14], packet[15]);
    packet[16..20].copy_from_slice(&new_dst.octets());
    packet[10..12].copy_from_slice(&[0, 0]);
    let ip_csum = ipv4_header_checksum(&packet[0..ihl]);
    packet[10..12].copy_from_slice(&ip_csum.to_be_bytes());
    recompute_l4_checksum_v4(packet, ihl, src, new_dst);
}

fn rewrite_ipv4_src_in_place(packet: &mut [u8], ihl: usize, new_src: Ipv4Addr) {
    let dst = Ipv4Addr::new(packet[16], packet[17], packet[18], packet[19]);
    packet[12..16].copy_from_slice(&new_src.octets());
    packet[10..12].copy_from_slice(&[0, 0]);
    let ip_csum = ipv4_header_checksum(&packet[0..ihl]);
    packet[10..12].copy_from_slice(&ip_csum.to_be_bytes());
    recompute_l4_checksum_v4(packet, ihl, new_src, dst);
}

fn recompute_l4_checksum_v4(packet: &mut [u8], ihl: usize, src: Ipv4Addr, dst: Ipv4Addr) {
    let proto = packet[9];
    match proto {
        17 if packet.len() >= ihl + 8 => {
            packet[ihl + 6..ihl + 8].copy_from_slice(&[0, 0]);
            let csum = transport_checksum_v4(src, dst, 17, &packet[ihl..]);
            let csum = if csum == 0 { 0xffff } else { csum };
            packet[ihl + 6..ihl + 8].copy_from_slice(&csum.to_be_bytes());
        }
        6 if packet.len() >= ihl + 20 => {
            packet[ihl + 16..ihl + 18].copy_from_slice(&[0, 0]);
            let csum = transport_checksum_v4(src, dst, 6, &packet[ihl..]);
            packet[ihl + 16..ihl + 18].copy_from_slice(&csum.to_be_bytes());
        }
        _ => {}
    }
}

fn rewrite_ipv6_dst_in_place(packet: &mut [u8], new_dst: Ipv6Addr) {
    let Ok(src_b) = <[u8; 16]>::try_from(&packet[8..24]) else {
        return;
    };
    let src = Ipv6Addr::from(src_b);
    packet[24..40].copy_from_slice(&new_dst.octets());
    recompute_l4_checksum_v6(packet, src, new_dst);
}

fn rewrite_ipv6_src_in_place(packet: &mut [u8], new_src: Ipv6Addr) {
    let Ok(dst_b) = <[u8; 16]>::try_from(&packet[24..40]) else {
        return;
    };
    let dst = Ipv6Addr::from(dst_b);
    packet[8..24].copy_from_slice(&new_src.octets());
    recompute_l4_checksum_v6(packet, new_src, dst);
}

fn recompute_l4_checksum_v6(packet: &mut [u8], src: Ipv6Addr, dst: Ipv6Addr) {
    let proto = packet[6];
    match proto {
        17 if packet.len() >= 48 => {
            packet[46..48].copy_from_slice(&[0, 0]);
            let csum = transport_checksum_v6(src, dst, 17, &packet[40..]);
            let csum = if csum == 0 { 0xffff } else { csum };
            packet[46..48].copy_from_slice(&csum.to_be_bytes());
        }
        6 if packet.len() >= 60 => {
            packet[56..58].copy_from_slice(&[0, 0]);
            let csum = transport_checksum_v6(src, dst, 6, &packet[40..]);
            packet[56..58].copy_from_slice(&csum.to_be_bytes());
        }
        _ => {}
    }
}

pub fn ipv4_header_checksum(header: &[u8]) -> u16 {
    finalize_ones_complement(sum_bytes(0, header))
}

pub fn transport_checksum_v4(src: Ipv4Addr, dst: Ipv4Addr, proto: u8, segment: &[u8]) -> u16 {
    let mut sum = 0u32;
    sum = sum_bytes(sum, &src.octets());
    sum = sum_bytes(sum, &dst.octets());
    sum += u32::from(proto);
    sum += segment.len() as u32;
    sum = sum_bytes(sum, segment);
    finalize_ones_complement(sum)
}

pub fn transport_checksum_v6(src: Ipv6Addr, dst: Ipv6Addr, proto: u8, segment: &[u8]) -> u16 {
    let mut sum = 0u32;
    sum = sum_bytes(sum, &src.octets());
    sum = sum_bytes(sum, &dst.octets());
    let len = segment.len() as u32;
    sum += (len >> 16) + (len & 0xffff);
    sum += u32::from(proto);
    sum = sum_bytes(sum, segment);
    finalize_ones_complement(sum)
}

fn sum_bytes(mut sum: u32, data: &[u8]) -> u32 {
    let mut chunks = data.chunks_exact(2);
    for chunk in &mut chunks {
        sum += u32::from(u16::from_be_bytes([chunk[0], chunk[1]]));
    }
    if let &[rem] = chunks.remainder() {
        sum += u32::from(u16::from_be_bytes([rem, 0]));
    }
    sum
}

fn finalize_ones_complement(mut sum: u32) -> u16 {
    while (sum >> 16) != 0 {
        sum = (sum & 0xffff) + (sum >> 16);
    }
    !(sum as u16)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn build_typed_query(domain: &str, txid: u16, qtype: u16) -> Vec<u8> {
        let mut q = build_a_query(domain, txid).unwrap();
        let len = q.len();
        q[len - 4..len - 2].copy_from_slice(&qtype.to_be_bytes());
        q
    }

    #[test]
    fn fast_nat_rewrites_regular_domain_and_restores_reply() {
        let cfg = SmartDnsConfig::build("smart_ai", "auto", None, None, &[]).unwrap();
        let nat = FastDnsNatTable::new();
        let q = build_a_query("habr.com", 0x4242).unwrap();
        let raw = build_udp_ip_packet(
            IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
            53120,
            IpAddr::V4(VIRTUAL_DNS_V4),
            53,
            &q,
        );
        let action = inspect_outbound_packet(BytesMut::from(raw.as_slice()), &cfg, &nat);
        let OutboundDnsAction::FastNatForward(forwarded) = action else {
            panic!("expected FastNatForward");
        };
        assert_eq!(
            Ipv4Addr::new(forwarded[16], forwarded[17], forwarded[18], forwarded[19]),
            CF_TUNNEL_DNS_V4
        );
        assert_eq!(ipv4_header_checksum(&forwarded[0..20]), 0);

        // Simulate 1.1.1.1 reply
        let mut resp = q.clone();
        resp[2] = 0x81;
        resp[3] = 0x80;
        let inbound_raw = build_udp_ip_packet(
            IpAddr::V4(CF_TUNNEL_DNS_V4),
            53,
            IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
            53120,
            &resp,
        );
        let restored = maybe_rewrite_inbound_fast_nat(Bytes::from(inbound_raw), &nat);
        assert_eq!(
            Ipv4Addr::new(restored[12], restored[13], restored[14], restored[15]),
            VIRTUAL_DNS_V4
        );
        assert_eq!(ipv4_header_checksum(&restored[0..20]), 0);
    }

    #[test]
    fn blocks_ddr_and_doh_canaries_with_nxdomain_in_selective_mode() {
        let cfg = SmartDnsConfig::build("smart_ai", "auto", None, None, &[]).unwrap();
        let nat = FastDnsNatTable::new();
        for canary in ["_dns.resolver.arpa", "use-application-dns.net", "chrome.cloudflare-dns.com"]
        {
            let q = build_typed_query(canary, 0x3344, QTYPE_SVCB);
            let raw = build_udp_ip_packet(
                IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
                51200,
                IpAddr::V4(VIRTUAL_DNS_V4),
                53,
                &q,
            );
            let action = inspect_outbound_packet(BytesMut::from(raw.as_slice()), &cfg, &nat);
            let OutboundDnsAction::ImmediateTunReply(reply) = action else {
                panic!("expected ImmediateTunReply NXDOMAIN for {canary}");
            };
            let dns = &reply[28..];
            assert_eq!(dns[3] & 0x0f, 3); // NXDOMAIN
        }
    }

    #[test]
    fn suppresses_https_ech_and_aaaa_for_ai_domains_and_intercepts_a() {
        let cfg = SmartDnsConfig::build("smart_ai", "auto", None, None, &[]).unwrap();
        let nat = FastDnsNatTable::new();

        for qtype in [QTYPE_HTTPS, QTYPE_AAAA] {
            let q = build_typed_query("gemini.google.com", 0x9988, qtype);
            let raw = build_udp_ip_packet(
                IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
                49000,
                IpAddr::V4(VIRTUAL_DNS_V4),
                53,
                &q,
            );
            let action = inspect_outbound_packet(BytesMut::from(raw.as_slice()), &cfg, &nat);
            let OutboundDnsAction::ImmediateTunReply(reply) = action else {
                panic!("expected ImmediateTunReply for qtype {qtype}");
            };
            let dns = &reply[28..];
            assert_eq!(u16::from_be_bytes([dns[0], dns[1]]), 0x9988);
            assert_eq!(dns[3] & 0x0f, 0); // NOERROR
            assert_eq!(u16::from_be_bytes([dns[6], dns[7]]), 0); // ANCOUNT=0
        }

        let qa = build_typed_query("chatgpt.com", 0x1122, QTYPE_A);
        let raw_a = build_udp_ip_packet(
            IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
            49001,
            IpAddr::V4(VIRTUAL_DNS_V4),
            53,
            &qa,
        );
        let action_a = inspect_outbound_packet(BytesMut::from(raw_a.as_slice()), &cfg, &nat);
        assert!(matches!(action_a, OutboundDnsAction::ResolveViaSmartDns(p) if p.qname == "chatgpt.com"));
    }

    #[test]
    fn rejects_private_rebinding_ips_and_accepts_public_relay_ips() {
        let mut resp = build_a_query("chatgpt.com", 0x0001).unwrap();
        resp[2] = 0x81;
        resp[3] = 0x80;
        resp[6..8].copy_from_slice(&1u16.to_be_bytes()); // ANCOUNT=1
        // Compressed name pointer 0xc00c, TYPE A, CLASS IN, TTL 120, RDLEN 4
        resp.extend_from_slice(&[0xc0, 0x0c, 0x00, 0x01, 0x00, 0x01, 0, 0, 0, 120, 0, 4]);
        let mut private_resp = resp.clone();
        private_resp.extend_from_slice(&[192, 168, 1, 1]);
        assert!(validate_and_rewrite_response(&private_resp, 0x7777).is_err());

        let mut public_resp = resp;
        public_resp.extend_from_slice(&[45, 90, 28, 10]);
        let ok = validate_and_rewrite_response(&public_resp, 0x7777).unwrap();
        assert!(ok.has_ip_answer);
        assert_eq!(u16::from_be_bytes([ok.wire[0], ok.wire[1]]), 0x7777);
        assert_eq!(ok.ttl, Duration::from_secs(120));
    }

    #[test]
    fn direct_domain_rule_bypasses_smart_dns_and_aaaa_suppression_in_full_custom() {
        let rules = vec![super::super::DomainRuleInput {
            domain: "youtube.com".to_owned(),
            target: "direct".to_owned(),
        }];
        let cfg = SmartDnsConfig::build_extended(
            "full_custom",
            "auto",
            None,
            "game_auto",
            None,
            None,
            &[],
            &rules,
        )
        .unwrap();
        let nat = FastDnsNatTable::new();

        for qtype in [QTYPE_A, QTYPE_AAAA] {
            let q = build_typed_query("www.youtube.com", 0x5522, qtype);
            let raw = build_udp_ip_packet(
                IpAddr::V4(Ipv4Addr::new(172, 16, 0, 2)),
                51111,
                IpAddr::V4(VIRTUAL_DNS_V4),
                53,
                &q,
            );
            let action = inspect_outbound_packet(BytesMut::from(raw.as_slice()), &cfg, &nat);
            assert!(
                matches!(action, OutboundDnsAction::FastNatForward(_)),
                "expected FastNatForward for direct domain rule on qtype {qtype}"
            );
        }
    }
}
