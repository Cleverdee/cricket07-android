"""Makes a roster file (.ros, what the game saves and the app's Rosters screen adds) from the player database and team
names in a data.gob, such as one apply_rosters.py wrote.

  make_ros.py <data.gob> <output.ros>

The format is described in android/app/src/main/java/com/cleverdee/cricket07/Rosters.java."""
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.join(HERE, "..", "tools")]

import ea_assets
import gobpatch
from cdf import CDF_ENTRY

TEAMINFO = "be2970b0ada8e42cf891ce60ffe69575.xml"
PLAYERS, TEAMS, NAMES, CREATED = 1200 * 360, 67 * 2808, 67 * 60, 80 * 48

TABLE = []
for i in range(256):
    v = i << 24
    for _ in range(8):
        v = (v << 1 ^ 0x04C11DB7 if v & 0x80000000 else v << 1) & 0xFFFFFFFF
    TABLE.append(v)


def crc(b):
    """EA's save checksum: CRC-32, high bit first, seeded with the first 4 bytes"""
    c = ~int.from_bytes(b[:4], "big") & 0xFFFFFFFF
    for x in b[4:]:
        c = (c << 8 & 0xFFFFFFFF | x) ^ TABLE[c >> 24]
    return ~c & 0xFFFFFFFF


def read(gob, name):
    with open(gob, "rb") as f:
        _, off, size = gobpatch.read_index(f)[name]
        f.seek(off)
        return ea_assets.maybe_decompress(f.read(size))


def team_names(xml):
    out = bytearray(NAMES)
    for m in re.finditer(r"<team\b([^>]*)>", xml.decode("latin1")):
        a = dict(re.findall(r'(\w+)\s*=\s*"([^"]*)"', m[1]))
        at = int(a["Index"]) * 60
        for key, off, size in (("TeamName", 0, 32), ("TeamNameShort", 32, 16), ("Abbreviation", 48, 4),
                               ("LogoAbbreviation", 52, 4)):
            v = a[key].encode("latin1")
            if len(v) >= size:
                raise ValueError(f"{key} too long: {a[key]}")
            out[at + off:at + off + len(v)] = v
        struct.pack_into("<i", out, at + 56, int(a["StandardOfCricket"]))
    return bytes(out)


def make(gob):
    db = read(gob, CDF_ENTRY)
    if len(db) != 4 + PLAYERS + TEAMS or struct.unpack_from("<I", db)[0] != 0xC00:
        raise ValueError("unexpected player database")
    body = db[4 + PLAYERS:] + db[4:4 + PLAYERS] + team_names(read(gob, TEAMINFO)) + bytes(CREATED)
    head = struct.pack("<6I", 0x4D433032, 28 + len(body), 0, len(body), 0, crc(body))
    return head + struct.pack("<I", crc(head)) + body


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    with open(sys.argv[2], "wb") as o:
        o.write(make(sys.argv[1]))
    print("wrote", sys.argv[2])
