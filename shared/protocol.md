# HomeNet sync protocol, v1

## Data
- **Device** `{id, name, kind: windows|android, at, hidden}`. Last writer (`at`, unix ms) wins.
- **Network** `{key, kind: wifi|mobile|ethernet|other|virtual, name, at}`. Last writer wins.
  - `wifi:<SSID>` is shared by all devices, so the home Wi-Fi merges by name.
  - `sim:<deviceId>:<id>`, `eth:<deviceId>:<name>` and `virtual:<deviceId>:<name>` belong to one device.
  - `wifi?:<deviceId>` and `sim?:<deviceId>` hold usage the system counted but did not attribute.
- **Pref** `{key, name, into, hotspot, at}`: the user's label, merge target, and the device whose hotspot
  this network is. Last writer wins.
- **Usage** `(device, network, hour) -> rx, tx, rev`. `hour` is unix seconds / 3600 (UTC).
  Only the owning device writes its usage. `rev` is a counter the owner raises once per write batch.

- **App name** `{app, name, at}`. `app` is `android:<package>` or `win:<exe or package family>`. Last writer wins.
- **App usage** `(device, network, app, day) -> rx, tx, rev`. `day` is the epoch day in the device's own time zone:
  systems record apps too coarsely for hours. Same ownership and `rev` rules as usage. Apps under 10 KB in a day are
  left out. A device may decline to share its apps; it then leaves itself out of `haveApps`,
  and sends only the names of apps other devices use.
- **Pref** with key `home` holds the household's Wi-Fi in `into`.

`have` maps device id to the highest `rev` held. A peer holding rev N of a device holds everything up to N,
so a delta always carries *all* rows above the other side's `have`, and is applied in one transaction.

## Household secret
20 random bytes, shown as base32 (RFC 4648, no padding) in 8 groups of 4.
- `encKey = HMAC-SHA256(secret, "homenet1 enc")`
- `tag = hex(first 8 bytes of HMAC-SHA256(secret, "homenet1 tag"))`

Pairing text (QR): `homenet1:<BASE32>?h=<ip:port>,<ip:port>`

## Transport
TCP, preferred port 47815, announced over mDNS as `_homenet._tcp` with TXT `t=<tag>` and `id=<deviceId>`.

Frame: 4-byte big-endian length, then `nonce(12) || AES-256-GCM(gzip(json)) || tag(16)`.
AAD is `homenet1|<n>|<hex of the nonce of frame 1>` with n = 1..4; for frame 1 the last part is empty.
Frame 1 may be at most 64 KiB; others 64 MiB.

1. client -> server `{v, from, have}`
2. server -> client delta
3. client -> server delta
4. server -> client `{v, from, have}` (acknowledgement)

Delta: `{v, from, have, devices, networks, prefs, usage: {device: {network: [[hour, rx, tx, rev]]}},
haveApps, appNames, apps: {device: {network: {app: [[day, rx, tx, rev]]}}}}`. `haveApps` is also in frame 1.
Either side may start; one exchange brings both up to date. Replays only repeat rows already merged.

## Household total
- `virtual` networks are left out (VPN traffic is already counted on the real network).
- A network whose pref names a visible device as `hotspot` is left out, since that device's SIM counted it.
- `into` redirects a network to another one for display.
