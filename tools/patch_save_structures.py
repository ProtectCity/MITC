#!/usr/bin/env python3
"""直接改存档：把 T2–T5 发动机结构按规则写入 region 文件（原地写方块，不动数据包）。

用法:
  python patch_save_structures.py --region <r.0.0.mca> [--write]

改动内容:
  - 在 r.0.0.mca 的 chunk (cx 1..4, cz 0..1) 中写入 T2–T5 结构（y=-60 起，与 T1 同高）
  - 重建目标 section 的 block_states（palette + data，最少 4 位打包）
  - 更新 4 个 Heightmaps（按列取 max(原, 新顶 +1)）
  - 修改过的 chunk 置 isLightOn=0 → 游戏加载时重算光照
"""
import importlib.util
import os
import shutil
import struct
import sys
import time
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import nbt_typed as nt  # noqa: E402

_spec = importlib.util.spec_from_file_location("engine_iso", os.path.join(HERE, "..", "repo", "tools", "engine_iso.py"))
ei = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ei)

# 结构底板角坐标（y 为最底层）
PLACEMENTS = {
    2: (22, -60, 9),
    3: (34, -60, 9),
    4: (48, -60, 9),
    5: (64, -60, 9),
}

STATE = {
    "I": ("create:industrial_iron_block", {}),
    "O": ("minecraft:obsidian", {}),
    "C": ("mitc:engine_controller", {"facing": "north"}),
    "P": ("mitc:engine_io_port", {}),
    "T": ("mitc:engine_thruster", {"facing": "down", "size": "1", "controller": "true", "active": "false"}),
}

MASK64 = 0xFFFFFFFFFFFFFFFF


def world_changes():
    """返回 {(wx, wy, wz): (name, props_dict)}"""
    out = {}
    for tier, (ox, oy, oz) in PLACEMENTS.items():
        for (dx, dy, dz), kind in ei.build(tier).items():
            name, props = STATE[kind]
            out[(ox + dx, oy + dy, oz + dz)] = (name, props)
    return out


def pal_key(comp):
    name = None
    props = []
    for k, v in comp.v:
        if k == "Name":
            name = v.v
        elif k == "Properties":
            props = [(pk, pv.v) for pk, pv in v.v]
    return name, tuple(sorted(props))


def make_pal_comp(name, props):
    fields = [("Name", nt.T(nt.STRING, name))]
    if props:
        fields.append(("Properties", nt.T(nt.COMPOUND, [(k, nt.T(nt.STRING, v)) for k, v in props])))
    return nt.T(nt.COMPOUND, fields)


def decode_indices(pal_len, data_tag):
    if data_tag is None:
        return [0] * 4096, 0
    bits = max(4, (pal_len - 1).bit_length())
    per = 64 // bits
    out = []
    for lv in data_tag.v:
        v = lv & MASK64
        for e in range(per):
            if len(out) >= 4096:
                break
            out.append((v >> (e * bits)) & ((1 << bits) - 1))
    return out[:4096], bits


def encode_indices(indices):
    raise NotImplementedError


def encode_long_array(indices, pal_len):
    bits = max(4, (pal_len - 1).bit_length())
    per = 64 // bits
    n = (4096 + per - 1) // per
    longs = [0] * n
    for i, eid in enumerate(indices):
        li, e = divmod(i, per)
        longs[li] |= (eid & ((1 << bits) - 1)) << (e * bits)
    # 转成有符号 int64
    return [x - (1 << 64) if x >= (1 << 63) else x for x in longs]


def decode_heightmap(longs):
    out = []
    for i in range(256):
        v = (longs[i // 7] & MASK64) >> ((i % 7) * 9)
        out.append(v & 0x1FF)
    return out


def encode_heightmap(vals):
    longs = [0] * 37
    for i, v in enumerate(vals):
        longs[i // 7] |= (v & 0x1FF) << ((i % 7) * 9)
    return [x - (1 << 64) if x >= (1 << 63) else x for x in longs]


def read_region(path):
    data = open(path, "rb").read()
    chunks = {}
    for idx in range(1024):
        loc = struct.unpack_from(">I", data, idx * 4)[0]
        if loc == 0:
            continue
        off = (loc >> 8) * 4096
        cnt = loc & 0xFF
        if off + 5 > len(data):
            continue
        length = struct.unpack_from(">I", data, off)[0]
        comp = data[off + 4]
        payload = data[off + 5:off + 4 + length]
        ts = struct.unpack_from(">I", data, 4096 + idx * 4)[0]
        chunks[idx] = (comp, payload, ts)
    return chunks


def write_region(path, chunks):
    out = bytearray(8192)
    sectors = 2
    for idx in sorted(chunks):
        comp, payload, ts = chunks[idx]
        raw = struct.pack(">I", len(payload) + 1) + bytes([comp]) + payload
        nsec = (len(raw) + 4095) // 4096
        struct.pack_into(">I", out, idx * 4, (sectors << 8) | nsec)
        struct.pack_into(">I", out, 4096 + idx * 4, ts & 0xFFFFFFFF)
        out += raw + b"\x00" * (nsec * 4096 - len(raw))
        sectors += nsec
    with open(path, "wb") as f:
        f.write(out)


def main():
    args = sys.argv[1:]
    region = None
    write = False
    for i, a in enumerate(args):
        if a == "--region":
            region = args[i + 1]
        elif a == "--write":
            write = True
    if not region:
        print(__doc__)
        return 1

    changes = world_changes()
    print("cells to place:", len(changes))
    by_chunk = {}
    for (wx, wy, wz), val in changes.items():
        cx, cz = wx >> 4, wz >> 4
        sy = wy >> 4
        lx, ly, lz = wx - cx * 16, wy - sy * 16, wz - cz * 16
        by_chunk.setdefault((cx, cz), []).append((sy, lx, ly, lz, val))

    chunks = read_region(region)
    modified = 0
    for (cx, cz), items in sorted(by_chunk.items()):
        idx = (cx & 31) + (cz & 31) * 32
        if idx not in chunks:
            print("!! chunk missing", cx, cz)
            continue
        comp, payload, ts = chunks[idx]
        raw = zlib.decompress(payload) if comp == 2 else payload
        name, root = nt.parse(raw)
        sections_tag = nt.cget(root, "sections")
        sections = {nt.cget(s, "Y").v: s for s in sections_tag.v[1]}
        if 0:
            pass
        # 按 section 分组修改
        per_sy = {}
        for sy, lx, ly, lz, val in items:
            per_sy.setdefault(sy, []).append((lx, ly, lz, val))
        top_per_col = {}
        for sy, cells in per_sy.items():
            sec = sections.get(sy)
            if sec is None:
                print("!! section missing", cx, cz, sy)
                continue
            bs = nt.cget(sec, "block_states")
            pal_list = nt.cget(bs, "palette")
            keys = [pal_key(p) for p in pal_list.v[1]]
            data_tag = nt.cget(bs, "data")
            indices, bits = decode_indices(len(keys), data_tag)
            new_keys = list(keys)
            for lx, ly, lz, (bname, props) in cells:
                k = (bname, tuple(sorted(props.items())))
                if k not in new_keys:
                    new_keys.append(k)
                eid = new_keys.index(k)
                idx_in = ly * 256 + lz * 16 + lx
                indices[idx_in] = eid
                wy = sy * 16 + ly
                top_per_col[(lx, lz)] = max(top_per_col.get((lx, lz), -999), wy)
            # 回写 palette / data
            pal_list.v = (10, [make_pal_comp(n, p) for n, p in new_keys])
            if len(new_keys) == 1:
                nt.cdel(bs, "data")
            else:
                longs = encode_long_array(indices, len(new_keys))
                nt.cset(bs, "data", nt.T(nt.LONG_ARRAY, tuple(longs)))
        # 更新 Heightmaps（本 chunk 有放置的列）
        hm = nt.cget(root, "Heightmaps")
        if hm is not None:
            for key in ("OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES", "WORLD_SURFACE"):
                tag = nt.cget(hm, key)
                if tag is None:
                    continue
                vals = decode_heightmap(tag.v)
                for (lx, lz), top in top_per_col.items():
                    col = lz * 16 + lx
                    vals[col] = max(vals[col], top + 1)
                nt.cset(hm, key, nt.T(nt.LONG_ARRAY, tuple(encode_heightmap(vals))))
        # 光照重算
        nt.cset(root, "isLightOn", nt.T(nt.BYTE, 0))
        new_payload = zlib.compress(nt.dump(root), 6)
        chunks[idx] = (2, new_payload, int(time.time()))
        modified += 1
        print("patched chunk (%d,%d) items=%d" % (cx, cz, len(items)))

    print("modified chunks:", modified)
    if write:
        if os.path.exists(region):
            bak = region + ".pre-structures-%s.bak" % time.strftime("%Y%m%d-%H%M%S")
            shutil.copy2(region, bak)
            print("backup:", bak)
        write_region(region, chunks)
        print("written:", region)
    else:
        print("(dry-run; add --write to apply)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
