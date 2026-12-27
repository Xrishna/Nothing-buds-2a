# CMF by Nothing Buds 2a (`B185`) Protocol Specification

Derived from:
1. Open-source references: `refs/ear-web` (`MainControl_hoothoot` / `donphan.js` / `ear_config_file.json`) and `refs/nothingctl` (`docs/protocol.md` §23).
2. Real hardware packet captures from `btsnoop_hci_261227_202527.log` and `btsnoop_hci_261227_205824.log` exchanged between Nothing X (`com.nothing.smartcenter`) and a Dark Grey CMF Buds 2a (`B185`, firmware `1.0.1.60`) on an Android 16 / HyperOS 3 tablet (Redmi Pad Pro 5G, `ruan_in`). Personal MAC addresses and paired device names have been redacted.

> [!NOTE]
> Captures revealed **two important differences** vs. `ear-web` / `nothingctl`:
> - **Ultra Bass write (`0xF051`) works on B185!** Nothing X sent 13 verified `0xF051` frames across levels 1–5 and Off, and the buds acknowledged every one with `0x7051`.
> - **Low Latency write (`0xF040`)** on Nothing X for B185 uses a **1-byte payload** (`01` = On, `02` = Off) rather than 2 bytes (`01 00` / `02 00`), acknowledged with `0x7040`.

---

## 1. Transport & Identity

| Service | UUID | Notes |
|---|---|---|
| Control SPP (RFCOMM) | `aeac4a03-dff5-498f-843a-34487cf133eb` | Resolve dynamically via SDP. Never hardcode an RFCOMM channel number. |
| Fast Pair Model Info | `df21fe2c-2515-4fdb-8886-f12c4d67927c` | Passive 7-byte read (`03 01 00 03 <3-byte ID>`). Observed: `70F8E3` (Dark Grey). |

- **HFP AT fingerprint observed:** `AT+XNTSF=B185\r`
- **Known B185 Fast Pair Model IDs:** `70F8E3` (Dark Grey — **hardware verified**), `ED5412` (Light Grey / White), `509CAE` (Orange).
- **Fallback mode:** Accepting any valid `0x55 0x60` or `0x55 0x20` framed B185 header is enabled by default so unmapped regional batches always connect.
- **Negotiated A2DP codecs (tablet `dumpsys bluetooth_manager`):** `AAC` (`44100 Hz`, 16-bit, Stereo, `mCodecSpecific1=133`), `SBC` (`44100 Hz`, 16-bit, Mono/Stereo).

---

## 2. Wire Framing

| Offset | Size | Field | Value |
|---|---|---|---|
| `0` | 1 | Start sync | `0x55` |
| `1` | 1 | Flags / Header byte 1 | `0x60` (TX & RX replies/ACKs) or `0x20` (unsolicited RX push, e.g. `0xE00E`) |
| `2` | 1 | Header byte 2 | `0x01` (TX & `0x60` RX) or `0x00` (`0x20` RX push) |
| `3..4` | 2 | Command ID | `uint16` little-endian |
| `5..6` | 2 | Payload length | `uint16` little-endian (`header[5]` low byte, `header[6]` high byte) |
| `7` | 1 | Operation ID | Rolling counter `0x01..0xFF` (wraps to `0x01` after `0xFF`) |
| `8..8+n-1` | `n` | Payload | Command-specific bytes |
| `8+n..9+n` | 2 | Trailing CRC-16 | Little-endian **CRC-16/MODBUS** (poly `0x8005` reflected / `0xA001`, init `0xFFFF`, no final XOR) |

### Real Hardware RX Trailing Bytes Observation (**VERIFIED**)
- Outgoing TX frames from Nothing X **100% compute CRC-16/MODBUS over header + payload** (`bytes[0..8+n-1]`, `check("123456789") == 0x4B37`).
- Incoming RX frames from B185 firmware `1.0.1.60` compute **CRC-16/MODBUS over the `payload` bytes only** (`bytes[8..8+n-1]`):
  - `0x4007` payload `0202640364` → `crc16_modbus(payload) == 0xBC1C` (LE `1cbc`, identical across op IDs `0x01`, `0x02`, `0x15`, `0x28`).
  - `0xE00E` (`55 20 00`) payload `00fcd908a3d228db` → `crc16_modbus(payload) == 0xEA52` (LE `52ea`).
  - `0x70xx` ACKs have empty payload → `crc16_modbus(b"") == 0xFFFF` (LE `ffff`).
- Therefore, the Kotlin inbound parser anchors on `0x55`, accepts `b1 in {0x60, 0x20}`, reassembles across chunk boundaries using `8 + uint16_le(len)`, and validates trailing 2 bytes against **either** `crc16(fullFrame)` (for compatibility with other revisions) **or** `crc16(payload)` (exact B185 hardware rule).

---

## 3. Verified B185 Command Table (TX / RX / Push)

Status legend:
- **HW-VERIFIED**: Seen directly in the user's `btsnoop_hci` capture with `com.nothing.smartcenter` on firmware `1.0.1.60`.
- **REF-VERIFIED**: Matches `ear-web` + `nothingctl` golden vectors; not exercised during this capture window.
- **EXPERIMENTAL**: Gated behind the Debug toggle in the app.

| Feature | TX Cmd | Payload (Hex) | RX / Ack / Push | Status | Notes |
|---|---|---|---|---|---|
| Battery Read | `0xC007` | *(empty)* | `0x4007` / `0xE001` | **HW-VERIFIED** | `N` entries at `payload[0]`; each pair `[deviceId, levelByte]`. `deviceId`: `2`=L, `3`=R, `4`=Case, `6`=Single. `levelByte & 0x7F` = `%`, `levelByte & 0x80` = charging. Observed: `02 02 64 03 64` (L=100%, R=100%), `02 02 5f 03 5f` (L=95%, R=95%). |
| Firmware Read | `0xC042` | *(empty)* | `0x4042` | **HW-VERIFIED** | ASCII payload (`312e302e312e3630` = `"1.0.1.60"`). |
| ANC Read | `0xC01E` | `03` (or empty) | `0x401E` / `0xE003` / `0x6003` | **HW-VERIFIED** | Byte `payload[1]` (frame offset 9) = mode (`01`=NC, `05`=Off, `07`=Transparency; `02/03/04` alias to NC). Observed reply: `02 01 00 01 01 00`. |
| ANC Set | `0xF00F` | `01 <mode> 00` | `0x700F` (empty) | **HW-VERIFIED** | `01 01 00`=NC On, `01 07 00`=Transparency, `01 05 00`=Off. |
| EQ Preset Read | `0xC050` | *(empty)* | `0x4050` | **HW-VERIFIED** | `payload[0]`: `0` or `7`=Dirac, `1`=Rock, `2`=Electronic, `3`=Pop, `4`=Vocals, `5`=Classical, `6`=Custom. |
| EQ Preset Set | `0xF01D` | `<preset> 00` | `0x701D` (empty) | **HW-VERIFIED** | Dirac=`07 00`, Rock=`01 00`, Electronic=`02 00`, Pop=`03 00`, Vocals=`04 00`, Classical=`05 00`, Custom=`06 00`. |
| Custom EQ Read | `0xC044` | *(empty)* | `0x4044` (44 B) | **HW-VERIFIED** | 3 bands (float32 LE): `140 Hz Q=0.8` (Bass), `980 Hz Q=0.7` (Mid), `6900 Hz Q=1.0` (Treble). |
| Custom EQ Set | `0xF041` | 53 B | `0x7041` | **REF-VERIFIED** | High shelf `6900.0 Hz`, peak `980.0 Hz`, low shelf `140.0 Hz`. Gated behind experimental toggle until capture-tested on B185. |
| Ultra Bass Read | `0xC04E` | *(empty)* | `0x404E` | **HW-VERIFIED** | `[enabled, level*2]`. Observed: `01 02` (On, Lvl 1), `01 0a` (On, Lvl 5). |
| Ultra Bass Set | `0xF051` | `<en> <lvl*2>` | `0x7051` (empty) | **HW-VERIFIED** | Off L1=`00 02`, On L1=`01 02`, L2=`01 04`, L3=`01 06`, L4=`01 08`, L5=`01 0a`. |
| Low Latency Read | `0xC041` | *(empty)* | `0x4041` | **HW-VERIFIED** | `payload[0]`: `01`=On, `02`=Off. |
| Low Latency Set | `0xF040` | `01` or `02` | `0x7040` (empty) | **HW-VERIFIED** | **1-byte payload on B185:** `01`=On, `02`=Off. |
| Gestures Read | `0xC018` | *(empty)* | `0x4018` | **HW-VERIFIED** | `payload[0]`=record count (observed `8`), 4 bytes per record `[dev, btn, gesture, action]`. |
| Dual Conn Read | `0xC027` | *(empty)* | `0x4027` | **HW-VERIFIED** | `payload[0]`: `01`=enabled, `00`=disabled. |
| Dual Conn Set | `0xF01A` | `01` or `00` | `0x701A` (empty) | **HW-VERIFIED** | `01`=On, `00`=Off (no reboot observed on B185). |
| Dual Conn List | `0xC028` | `<startIdx>` | `0x4028` | **HW-VERIFIED** | Paginated list of paired hosts (flags, 6B MAC, nameLen, UTF-8 name). |
| Dual Conn Push | *(push)* | — | `0xE00E` (`55 20 00`) | **HW-VERIFIED** | `payload[0]`=connected flag, `payload[1..6]`=MAC. |
| UTC Time Sync | `0xF00A` | 4B Unix BE | `0x700A` (empty) | **HW-VERIFIED** | Sent on connect. |
| Find My Earbuds | `0xF002` | `02 01` / `03 01` / `02 00` / `03 00` | `0x7002` | **EXPERIMENTAL** | Not exercised during capture; `ear-web` uses device id `2` (L) / `3` (R) + state `01` (ring) / `00` (stop). Gated behind Experimental Debug toggle. |
| Unknown Read | `0xC00D` | *(empty)* | `0x400D` (`406b3000`) | **HW-OBSERVED** | Read-only; not interpreted. |
| Unknown Read | `0xC063` | *(empty)* | *(not replied)* | **HW-OBSERVED** | Read-only; not interpreted. |
| Extended Time | `0xF070` | 4B Unix + `0x17` | — | **HW-OBSERVED** | Sent right after `0xF00A` (`0x17` = timezone offset quarter-hours / UTC+5:30). |
| Debug/Analytics | `0xFC21` / `0xFC22` | chunked | `0x7C21` / `0x7C22` | **HW-OBSERVED** | Ignored by companion app (telemetry dump). |

---

## 4. Golden TX Vectors (op = `0x01`, CRC-16/MODBUS LE)

| Command | Hex Frame |
|---|---|
| Battery Read (`0xC007`) | `55600107c0000001acdf` |
| Listening Mode EQ Read (`0xC050`) | `55600150c0000001d913` |
| Firmware Read (`0xC042`) | `55600142c00000016110` |
| ANC Read (`0xC01E`, empty) | `5560011ec0000001b11d` |
| Ultra Bass Read (`0xC04E`) | `5560014ec00000017111` |
| Low Latency Read (`0xC041`) | `55600141c00000012510` |
| ANC Off (`0xF00F 010500`) | `5560010ff0030001010500fb17` |
| ANC Transparency (`0xF00F 010700`) | `5560010ff0030001010700fa77` |
| ANC On (`0xF00F 010100`) | `5560010ff0030001010100f9d7` |
| EQ Dirac (`0xF01D 0700`) | `5560011df00200010700f959` |
| EQ Rock (`0xF01D 0100`) | `5560011df00200010100faf9` |
| EQ Electronic (`0xF01D 0200`) | `5560011df00200010200fa09` |
| EQ Pop (`0xF01D 0300`) | `5560011df00200010300fb99` |
| EQ Vocals (`0xF01D 0400`) | `5560011df00200010400f9a9` |
| EQ Classical (`0xF01D 0500`) | `5560011df00200010500f839` |
| EQ Custom (`0xF01D 0600`) | `5560011df00200010600f8c9` |
| Bass On Level 5 (`0xF051 010a`) | `55600151f0020001010af73a` |
| Bass Off Level 1 (`0xF051 0002`) | `55600151f00200010002f76c` |
| Low Latency On (`0xF040 01`) | `55600140f0010001015032` |
| Low Latency Off (`0xF040 02`) | `55600140f0010001021033` |
| ANC Read (`0xC01E 03`) | `5560011ec0010001039c89` |
| Dual Connection Off (`0xF01A 00`) | `5560011af0010001009d08` |
| Dual Connection On (`0xF01A 01`) | `5560011af0010001015cc8` |
