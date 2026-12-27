#!/usr/bin/env python3
"""
Parse Android btsnoop_hci.log files to extract L2CAP -> RFCOMM frames exchanged
with Nothing X for CMF Buds 2a (B185).

Supports standard btsnoop v1 (datalink 1002 = H4 UART HCI).
Verifies CRC-16/MODBUS (poly 0x8005 reflected / 0xA001, init 0xFFFF, no xorout)
and handles both 0x55 0x60 and 0x55 0x20 Nothing/CMF SPP frames.
"""

from __future__ import annotations
import argparse
import glob
import os
import struct
import sys
from collections import defaultdict
from dataclasses import dataclass


def crc16_modbus(data: bytes) -> int:
    crc = 0xFFFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc >> 1) ^ 0xA001) if (crc & 1) else (crc >> 1)
    return crc & 0xFFFF


KNOWN_CMDS = {
    0xC007: "BatteryRead",
    0x4007: "BatteryReply",
    0xE001: "BatteryPush",
    0xC01C: "ModelIdRead",
    0x401C: "ModelIdReply",
    0xC006: "SerialRead",
    0x4006: "SerialReply",
    0xC042: "FirmwareRead",
    0x4042: "FirmwareReply",
    0xC01E: "AncRead",
    0x401E: "AncReply",
    0xE003: "AncPush",
    0x6003: "AncPush6003",
    0xF00F: "AncSet",
    0x700F: "AncAck",
    0xC050: "ListeningModeEqRead",
    0x4050: "ListeningModeEqReply",
    0xF01D: "ListeningModeEqSet",
    0x701D: "ListeningModeEqAck",
    0xC044: "CustomEqRead",
    0x4044: "CustomEqReply",
    0xF041: "CustomEqSet",
    0x7041: "CustomEqAck",
    0xC04C: "AdvancedEqStatusRead",
    0x404C: "AdvancedEqStatusReply",
    0xC04E: "BassEnhanceRead",
    0x404E: "BassEnhanceReply",
    0xF051: "BassEnhanceSet",
    0x7051: "BassEnhanceAck",
    0xC041: "LowLatencyRead",
    0x4041: "LowLatencyReply",
    0xF040: "LowLatencySet",
    0x7040: "LowLatencyAck",
    0xC018: "GesturesRead",
    0x4018: "GesturesReply",
    0xF003: "GestureSet",
    0x7003: "GestureAck",
    0xC027: "DualConnEnabledRead",
    0x4027: "DualConnEnabledReply",
    0xF01A: "DualConnEnabledSet",
    0x701A: "DualConnEnabledAck",
    0xC028: "DualConnListRead",
    0x4028: "DualConnListReply",
    0xF01B: "DualConnDeviceAction",
    0x701B: "DualConnDeviceAck",
    0xE00E: "DualConnPush",
    0xF00A: "UtcTimeSet",
    0x700A: "UtcTimeAck",
    0xF002: "FindMyRingSet",
    0x7002: "FindMyRingAck",
    0xC00E: "InEarRead",
    0x400E: "InEarReply",
    0xC029: "CodecRead",
    0x4029: "CodecReply",
    0xC04F: "SpatialRead",
    0x404F: "SpatialReply",
}


@dataclass
class SppFrame:
    timestamp_us: int
    direction: str  # "TX" or "RX"
    dlci: int
    hdr_b1: int
    hdr_b2: int
    cmd_id: int
    op_id: int
    payload: bytes
    raw: bytes
    crc_ok: bool | None


def parse_btsnoop(path: str):
    data = open(path, "rb").read()
    if data[:8] != b"btsnoop\x00":
        raise ValueError(f"Not a btsnoop file: {path}")
    version, datalink = struct.unpack_from(">II", data, 8)
    print(f"# File: {os.path.basename(path)} ({len(data)} bytes) version={version} datalink={datalink}")

    offset = 16
    # Reassemble ACL fragments per (direction, conn_handle)
    acl_buf: dict[tuple[str, int], bytes] = {}
    # Map (direction, conn_handle, cid) -> rfcomm flag (track RFCOMM PSM=0x0003)
    rfcomm_cids: set[tuple[int, int]] = set()
    # Map (direction, conn_handle, dc_cid) -> sc_cid
    l2cap_scid_to_psm: dict[tuple[int, int], int] = {}
    rfcomm_stream: dict[tuple[str, int, int], bytearray] = defaultdict(bytearray)
    all_raw_rfcomm: list[tuple[int, str, int, int, bytes]] = []

    pkt_idx = 0
    while offset + 24 <= len(data):
        orig_len, incl_len, flags, drops, ts = struct.unpack_from(">IIIIQ", data, offset)
        offset += 24
        pkt = data[offset : offset + incl_len]
        offset += incl_len
        pkt_idx += 1
        if not pkt or datalink != 1002:
            continue
        direction = "RX" if (flags & 1) else "TX"
        if pkt[0] != 0x02 or len(pkt) < 5:  # ACL Data
            continue
        handle_flags, acl_len = struct.unpack_from("<HH", pkt, 1)
        handle = handle_flags & 0x0FFF
        pb = (handle_flags >> 12) & 0x03
        acl_payload = pkt[5 : 5 + acl_len]

        key = (direction, handle)
        if pb in (0x00, 0x02):  # start of L2CAP PDU
            acl_buf[key] = acl_payload
        elif pb == 0x01 and key in acl_buf:  # continuation
            acl_buf[key] += acl_payload
        else:
            continue

        buf = acl_buf[key]
        while len(buf) >= 4:
            l2_len, l2_cid = struct.unpack_from("<HH", buf, 0)
            if len(buf) < 4 + l2_len:
                break
            l2_payload = buf[4 : 4 + l2_len]
            buf = buf[4 + l2_len :]
            acl_buf[key] = buf

            # L2CAP signaling channel 0x0001
            if l2_cid == 0x0001 and len(l2_payload) >= 4:
                sig_off = 0
                while sig_off + 4 <= len(l2_payload):
                    code, ident, slen = struct.unpack_from("<BBH", l2_payload, sig_off)
                    spay = l2_payload[sig_off + 4 : sig_off + 4 + slen]
                    sig_off += 4 + slen
                    if code == 0x02 and len(spay) >= 4:  # Connection Req
                        psm, scid = struct.unpack_from("<HH", spay, 0)
                        if psm == 0x0003:  # RFCOMM
                            l2cap_scid_to_psm[(handle, scid)] = psm
                            rfcomm_cids.add((handle, scid))
                    elif code == 0x03 and len(spay) >= 8:  # Connection Rsp
                        dcid, scid, result, status = struct.unpack_from("<HHHH", spay, 0)
                        if result == 0 and (handle, scid) in rfcomm_cids:
                            rfcomm_cids.add((handle, dcid))
                            l2cap_scid_to_psm[(handle, dcid)] = 0x0003
                continue

            # Parse RFCOMM UIH frames (also heuristically inspect any dynamic CID containing 0x55 0x60/0x20)
            if (handle, l2_cid) in rfcomm_cids or (len(l2_payload) >= 6 and (b"\x55\x60\x01" in l2_payload or b"\x55\x20\x01" in l2_payload)):
                if len(l2_payload) >= 4:
                    addr = l2_payload[0]
                    ctrl = l2_payload[1]
                    if (ctrl & 0xEF) == 0xEF:  # UIH
                        dlci = (addr >> 2) & 0x3F
                        poll = (ctrl >> 4) & 1
                        idx = 2
                        rlen_b = l2_payload[idx]
                        idx += 1
                        if (rlen_b & 1) == 1:
                            rlen = rlen_b >> 1
                        elif idx < len(l2_payload):
                            rlen = (rlen_b >> 1) | (l2_payload[idx] << 7)
                            idx += 1
                        else:
                            continue
                        if poll and idx < len(l2_payload):
                            idx += 1  # credit byte
                        if dlci == 0:
                            continue  # RFCOMM mux ctrl
                        rpay = l2_payload[idx : idx + rlen]
                        if rpay:
                            all_raw_rfcomm.append((ts, direction, handle, dlci, rpay))
                            rfcomm_stream[(direction, handle, dlci)].extend(rpay)

    # Extract Nothing/CMF frames from reassembled streams
    frames: list[SppFrame] = []
    non_nothing_dlcis: dict[tuple[int, int], int] = defaultdict(int)
    for (direction, handle, dlci), raw_stream in sorted(rfcomm_stream.items()):
        i = 0
        found_any = 0
        while i < len(raw_stream):
            if raw_stream[i] != 0x55:
                i += 1
                continue
            if i + 8 > len(raw_stream):
                break
            b1, b2 = raw_stream[i + 1], raw_stream[i + 2]
            if b1 not in (0x60, 0x20, 0x00, 0x40) or b2 not in (0x01, 0x00, 0x02):
                i += 1
                continue
            cmd_id = raw_stream[i + 3] | (raw_stream[i + 4] << 8)
            plen = raw_stream[i + 5] | (raw_stream[i + 6] << 8)
            if plen > 512:
                i += 1
                continue
            body_end = i + 8 + plen
            if body_end > len(raw_stream):
                break
            body = bytes(raw_stream[i:body_end])
            crc_ok = None
            raw = body
            if body_end + 2 <= len(raw_stream):
                rx_crc = raw_stream[body_end] | (raw_stream[body_end + 1] << 8)
                calc_full = crc16_modbus(body)
                calc_payload = crc16_modbus(body[8:])
                if rx_crc == calc_full or rx_crc == calc_payload:
                    crc_ok = True
                    raw = bytes(raw_stream[i : body_end + 2])
                    i = body_end + 2
                else:
                    crc_ok = False
                    i = body_end
            else:
                i = body_end
            op_id = body[7]
            payload = body[8:]
            frames.append(SppFrame(0, direction, dlci, b1, b2, cmd_id, op_id, payload, raw, crc_ok))
            found_any += 1
        if found_any == 0:
            non_nothing_dlcis[(handle, dlci)] += len(raw_stream)

    print(f"Total ACL packets scanned: {pkt_idx}, RFCOMM UIH chunks: {len(all_raw_rfcomm)}, Nothing frames: {len(frames)}")
    if non_nothing_dlcis:
        print("Other RFCOMM streams (non-Nothing, e.g. Fast Pair / HFP AT):")
        for (h, d), sz in sorted(non_nothing_dlcis.items()):
            samples = [p for (_, dr, hh, dd, p) in all_raw_rfcomm if hh == h and dd == d][:4]
            print(f"  handle=0x{h:03x} dlci={d} total={sz}B samples={[s.hex() for s in samples]}")

    # Check for 7-byte Fast Pair model ID message on any DLCI
    for ts, direction, h, dlci, pay in all_raw_rfcomm:
        if len(pay) == 7 and direction == "RX":
            print(f"  [7B RX] handle=0x{h:03x} dlci={dlci}: {pay.hex()} (bytes[4:7]={pay[4:7].hex().upper()})")
        if b"CMF" in pay or b"B185" in pay or b"70f8" in pay.lower() or b"\x70\xf8\xe3" in pay:
            print(f"  [MATCH] {direction} handle=0x{h:03x} dlci={dlci}: {pay.hex()} ascii={pay!r}")

    return frames


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("logs", nargs="*")
    args = parser.parse_args()
    logs = args.logs or sorted(glob.glob(".scratch_refs/bugreport_bt/FS/data/misc/bluetooth/logs/*.log"))
    if not logs:
        print("No logs found.")
        return 1

    all_frames: list[SppFrame] = []
    for path in logs:
        all_frames.extend(parse_btsnoop(path))

    print(f"\n=== SUMMARY OF NOTHING/CMF FRAMES ({len(all_frames)} total) ===")
    by_cmd: dict[tuple[str, int], list[SppFrame]] = defaultdict(list)
    for f in all_frames:
        by_cmd[(f.direction, f.cmd_id)].append(f)

    for (d, cid), flist in sorted(by_cmd.items(), key=lambda x: (x[0][1], x[0][0])):
        name = KNOWN_CMDS.get(cid, "UNKNOWN")
        crc_stats = {True: 0, False: 0, None: 0}
        for f in flist:
            crc_stats[f.crc_ok] += 1
        print(f"  {d} 0x{cid:04X} ({name:22s}) count={len(flist):3d} hdrs={sorted({f'{f.hdr_b1:02x}{f.hdr_b2:02x}' for f in flist})} crc={crc_stats}")
        seen = []
        for f in flist:
            hx = f.payload.hex()
            if hx not in seen:
                seen.append(hx)
                if len(seen) <= 6:
                    print(f"      op=0x{f.op_id:02x} len={len(f.payload):2d} payload={hx} raw={f.raw.hex()}")


if __name__ == "__main__":
    sys.exit(main() or 0)
